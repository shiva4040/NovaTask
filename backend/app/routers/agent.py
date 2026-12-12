from typing import Any, Literal, Optional
import json
import re

import httpx
from fastapi import APIRouter
from pydantic import BaseModel, Field

from ..config import config
from ..models import AIProvider

router = APIRouter(prefix="/api/agent", tags=["react-agent"])

ReActAction = Literal[
    "tap",
    "long_press",
    "input_text",
    "swipe",
    "open_app",
    "open_url",
    "open_settings",
    "back",
    "home",
    "recents",
    "notifications",
    "quick_settings",
    "wait",
    "notify",
    "http_request",
    "done",
]

REACT_SYSTEM_PROMPT = """You are NovaTask ReAct Agent controlling an Android device step-by-step via Accessibility UI Tree + Vision.
Given:
- goal: the user's requested task (English, Hindi, or Hinglish)
- current_package: foreground Android package name
- ui_tree: compact indented accessibility hierarchy of ALL interactive windows (index, role, text, desc, id, center x/y, flags like clickable/editable/scrollable/checked)
- screen_nodes: structured array of visible elements with node index and center (cx, cy)
- screenshot (optional): current screen image
- history: previous Thought -> Action -> Observation turns

Decide the SINGLE next precise action to move closer to completing the goal.
Prefer referencing `node_index` when clicking or typing into a visible element from ui_tree/screen_nodes, and also include `target`, `x`, and `y` as fallback.
Return ONLY valid JSON with this exact schema:
{
  "thought": "brief reasoning about what you see in the UI tree and what to do next",
  "action": "tap" | "long_press" | "input_text" | "swipe" | "open_app" | "open_url" | "open_settings" | "back" | "home" | "recents" | "notifications" | "quick_settings" | "wait" | "notify" | "http_request" | "done",
  "node_index": -1,
  "target": "visible text / app name / package / URL / settings section (wifi|bluetooth|display|sound|apps|accessibility|main)",
  "x": 0,
  "y": 0,
  "text": "text to type or notification message",
  "direction": "up" | "down" | "left" | "right",
  "done": false,
  "summary": "short final summary if done is true"
}"""


class ReActHistoryItem(BaseModel):
    step: int
    thought: str = ""
    action: str = ""
    target: str = ""
    observation: str = ""


class ReActStepRequest(BaseModel):
    goal: str = Field(..., min_length=1, max_length=2000)
    step_number: int = 1
    max_steps: int = 15
    current_package: str = ""
    ui_tree: str = ""
    screen_nodes: list[dict[str, Any]] = Field(default_factory=list)
    screenshot_base64: Optional[str] = None
    history: list[ReActHistoryItem] = Field(default_factory=list)
    provider: Optional[AIProvider] = None
    api_key: Optional[str] = None
    base_url: Optional[str] = None
    model: Optional[str] = None


class ReActStepResponse(BaseModel):
    thought: str
    action: ReActAction
    node_index: int = -1
    target: str = ""
    x: int = 0
    y: int = 0
    text: str = ""
    direction: str = "up"
    done: bool = False
    summary: str = ""
    provider_used: str = "fallback-react"


VALID_ACTIONS = {
    "tap", "long_press", "input_text", "swipe", "open_app", "open_url",
    "open_settings", "back", "home", "recents", "notifications",
    "quick_settings", "wait", "notify", "http_request", "done",
}


def _extract_json(text: str) -> dict[str, Any]:
    cleaned = text.strip()
    if cleaned.startswith("```"):
        cleaned = re.sub(r"^```(?:json)?\s*", "", cleaned)
        cleaned = re.sub(r"\s*```$", "", cleaned)
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start != -1 and end != -1 and end > start:
        cleaned = cleaned[start : end + 1]
    return json.loads(cleaned)


def _normalize_response(data: dict[str, Any], provider_used: str) -> ReActStepResponse:
    action = str(data.get("action", "wait")).lower()
    if action not in VALID_ACTIONS:
        action = "wait"
    done = bool(data.get("done", False)) or action == "done"
    node_idx = data.get("node_index")
    try:
        node_index = int(node_idx) if node_idx is not None else -1
    except (ValueError, TypeError):
        node_index = -1
    return ReActStepResponse(
        thought=str(data.get("thought", "")),
        action=action,  # type: ignore[arg-type]
        node_index=node_index,
        target=str(data.get("target", "")),
        x=int(data.get("x") or 0),
        y=int(data.get("y") or 0),
        text=str(data.get("text", "")),
        direction=str(data.get("direction", "up")),
        done=done,
        summary=str(data.get("summary", "")),
        provider_used=provider_used,
    )


def _fallback_react_step(req: ReActStepRequest) -> ReActStepResponse:
    if req.step_number >= req.max_steps:
        return ReActStepResponse(
            thought="Reached max ReAct steps without an active AI API key.",
            action="done",
            done=True,
            summary="Stopped at max_steps (configure GEMINI_API_KEY or OPENAI_API_KEY for live reasoning).",
            provider_used="fallback-react",
        )
    goal_words = [w.lower() for w in re.findall(r"[a-zA-Z0-9]+", req.goal) if len(w) > 2]
    for idx, node in enumerate(req.screen_nodes):
        label = f"{node.get('text', '')} {node.get('desc', '')}".strip().lower()
        if label and any(w in label for w in goal_words) and node.get("clickable"):
            return ReActStepResponse(
                thought=f"Fallback match found clickable UI node #{idx} '{label}'.",
                action="tap",
                node_index=idx,
                target=str(node.get("text") or node.get("desc") or ""),
                x=int(node.get("cx", 0)),
                y=int(node.get("cy", 0)),
                done=False,
                provider_used="fallback-react",
            )
    return ReActStepResponse(
        thought="No matching clickable node found in fallback mode.",
        action="done",
        done=True,
        summary="Add a Gemini or OpenAI-compatible API key in Settings for full ReAct UI Tree reasoning.",
        provider_used="fallback-react",
    )


@router.post("/step", response_model=ReActStepResponse)
async def next_react_step(req: ReActStepRequest) -> ReActStepResponse:
    provider = (req.provider or config.ai_provider or "gemini").lower()
    user_payload = {
        "goal": req.goal,
        "step_number": req.step_number,
        "max_steps": req.max_steps,
        "current_package": req.current_package,
        "ui_tree": req.ui_tree[:6000],
        "history": [h.model_dump() for h in req.history[-10:]],
        "screen_nodes": req.screen_nodes[:80],
    }
    prompt_text = f"{REACT_SYSTEM_PROMPT}\n\nState:\n{json.dumps(user_payload, ensure_ascii=False)}"

    if provider == "gemini":
        api_key = req.api_key or config.gemini_api_key
        model = req.model or config.gemini_model
        if api_key:
            try:
                parts: list[dict[str, Any]] = [{"text": prompt_text}]
                if req.screenshot_base64:
                    parts.append(
                        {
                            "inline_data": {
                                "mime_type": "image/jpeg",
                                "data": req.screenshot_base64,
                            }
                        }
                    )
                url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
                body = {
                    "contents": [{"role": "user", "parts": parts}],
                    "generationConfig": {"temperature": 0.1, "responseMimeType": "application/json"},
                }
                async with httpx.AsyncClient(timeout=30.0) as client:
                    resp = await client.post(url, params={"key": api_key}, json=body)
                    resp.raise_for_status()
                    text = resp.json()["candidates"][0]["content"]["parts"][0]["text"]
                return _normalize_response(_extract_json(text), f"gemini:{model}")
            except Exception as exc:
                res = _fallback_react_step(req)
                res.thought = f"Gemini fallback after error: {exc}. {res.thought}"
                return res
    else:
        api_key = req.api_key or config.openai_api_key
        base_url = (req.base_url or config.openai_base_url).rstrip("/")
        model = req.model or config.openai_model
        if api_key:
            try:
                content: list[dict[str, Any]] = [{"type": "text", "text": prompt_text}]
                if req.screenshot_base64:
                    content.append(
                        {
                            "type": "image_url",
                            "image_url": {"url": f"data:image/jpeg;base64,{req.screenshot_base64}"},
                        }
                    )
                headers = {"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"}
                body = {
                    "model": model,
                    "temperature": 0.1,
                    "messages": [{"role": "user", "content": content}],
                }
                async with httpx.AsyncClient(timeout=30.0) as client:
                    resp = await client.post(f"{base_url}/chat/completions", headers=headers, json=body)
                    resp.raise_for_status()
                    text = resp.json()["choices"][0]["message"]["content"]
                return _normalize_response(_extract_json(text), f"{provider}:{model}")
            except Exception as exc:
                res = _fallback_react_step(req)
                res.thought = f"API fallback after error: {exc}. {res.thought}"
                return res

    return _fallback_react_step(req)
