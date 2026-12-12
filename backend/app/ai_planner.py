import json
import re
from typing import Optional

import httpx

from .config import config
from .models import PlanRequest, PlanResponse, RepeatRule, TaskStepCreate

VALID_ACTIONS = {"notify", "open_app", "http_request", "wait", "note", "tap_hint", "input_text"}

SYSTEM_PROMPT = """You are NovaTask-API, a structured AI task planner.
Convert the user's natural language request (English, Hindi, or Hinglish) into a concise JSON object with this exact schema:
{
  "title": "short task title",
  "description": "one-sentence summary",
  "repeat_rule": "none" | "hourly" | "daily" | "weekly",
  "steps": [
    {
      "order_index": 0,
      "title": "clear imperative step",
      "action_type": "notify" | "open_app" | "http_request" | "wait" | "note" | "tap_hint" | "input_text",
      "target": "app name, URL, or element hint",
      "payload": {}
    }
  ]
}
Return ONLY valid JSON without markdown code fences."""


def _extract_json(text: str) -> dict:
    cleaned = text.strip()
    if cleaned.startswith("```"):
        cleaned = re.sub(r"^```(?:json)?\s*", "", cleaned)
        cleaned = re.sub(r"\s*```$", "", cleaned)
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start != -1 and end != -1 and end > start:
        cleaned = cleaned[start : end + 1]
    return json.loads(cleaned)


def _normalize_steps(raw_steps: list[dict]) -> list[TaskStepCreate]:
    steps: list[TaskStepCreate] = []
    for idx, item in enumerate(raw_steps):
        action = str(item.get("action_type", "note")).lower()
        if action not in VALID_ACTIONS:
            action = "note"
        steps.append(
            TaskStepCreate(
                order_index=int(item.get("order_index", idx)),
                title=str(item.get("title", f"Step {idx + 1}")).strip() or f"Step {idx + 1}",
                action_type=action,  # type: ignore[arg-type]
                target=str(item.get("target", "")),
                payload=item.get("payload") if isinstance(item.get("payload"), dict) else {},
            )
        )
    return steps


def _fallback_plan(prompt: str, repeat_rule: RepeatRule) -> PlanResponse:
    p_low = prompt.lower()
    inferred_repeat: RepeatRule = repeat_rule
    if inferred_repeat == "none":
        if any(w in p_low for w in ("daily", "every day", "roz", "har din")):
            inferred_repeat = "daily"
        elif any(w in p_low for w in ("weekly", "every week", "har hafte")):
            inferred_repeat = "weekly"
        elif any(w in p_low for w in ("hourly", "every hour", "har ghante")):
            inferred_repeat = "hourly"

    parts = [s.strip() for s in re.split(r"\bthen\b|\baur\b|,|;", prompt, flags=re.IGNORECASE) if s.strip()]
    if not parts:
        parts = [prompt.strip()]

    steps: list[TaskStepCreate] = []
    for idx, part in enumerate(parts):
        pl = part.lower()
        if any(k in pl for k in ("open", "launch", "kholo", "start")):
            action = "open_app"
        elif any(k in pl for k in ("http", "api", "webhook", "call ", "fetch")):
            action = "http_request"
        elif any(k in pl for k in ("wait", "sleep", "delay", "ruko")):
            action = "wait"
        elif any(k in pl for k in ("remind", "notify", "alert", "yaad")):
            action = "notify"
        elif any(k in pl for k in ("type", "write", "likho", "message", "send")):
            action = "input_text"
        else:
            action = "note"
        steps.append(
            TaskStepCreate(
                order_index=idx,
                title=part[0].upper() + part[1:] if len(part) > 1 else part,
                action_type=action,  # type: ignore[arg-type]
                target=part,
                payload={"source": "fallback"},
            )
        )

    title = prompt.strip()
    if len(title) > 56:
        title = title[:53].rstrip() + "..."
    return PlanResponse(
        title=title,
        description=f"Step-wise plan generated for: {prompt.strip()}",
        repeat_rule=inferred_repeat,
        provider_used="fallback-parser",
        steps=steps,
    )


async def _call_gemini(prompt: str, api_key: str, model: str) -> dict:
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
    body = {
        "contents": [
            {"role": "user", "parts": [{"text": f"{SYSTEM_PROMPT}\n\nRequest: {prompt}"}]}
        ],
        "generationConfig": {"temperature": 0.2, "responseMimeType": "application/json"},
    }
    async with httpx.AsyncClient(timeout=30.0) as client:
        resp = await client.post(url, params={"key": api_key}, json=body)
        resp.raise_for_status()
        data = resp.json()
    text = data["candidates"][0]["content"]["parts"][0]["text"]
    return _extract_json(text)


async def _call_openai_compat(prompt: str, api_key: str, base_url: str, model: str) -> dict:
    url = f"{base_url.rstrip('/')}/chat/completions"
    headers = {"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"}
    body = {
        "model": model,
        "temperature": 0.2,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": prompt},
        ],
    }
    async with httpx.AsyncClient(timeout=30.0) as client:
        resp = await client.post(url, headers=headers, json=body)
        resp.raise_for_status()
        data = resp.json()
    text = data["choices"][0]["message"]["content"]
    return _extract_json(text)


async def generate_plan(req: PlanRequest) -> PlanResponse:
    provider = (req.provider or config.ai_provider or "gemini").lower()
    if provider == "gemini":
        api_key = req.api_key or config.gemini_api_key
        model = req.model or config.gemini_model
        if api_key:
            try:
                parsed = await _call_gemini(req.prompt, api_key, model)
                repeat = parsed.get("repeat_rule", req.repeat_rule)
                if repeat not in ("none", "hourly", "daily", "weekly"):
                    repeat = req.repeat_rule
                return PlanResponse(
                    title=str(parsed.get("title") or req.prompt[:56]).strip(),
                    description=str(parsed.get("description") or "").strip(),
                    repeat_rule=repeat,  # type: ignore[arg-type]
                    provider_used=f"gemini:{model}",
                    steps=_normalize_steps(parsed.get("steps") or []),
                )
            except Exception:
                return _fallback_plan(req.prompt, req.repeat_rule)
    else:
        api_key = req.api_key or config.openai_api_key
        base_url = req.base_url or config.openai_base_url
        model = req.model or config.openai_model
        if api_key:
            try:
                parsed = await _call_openai_compat(req.prompt, api_key, base_url, model)
                repeat = parsed.get("repeat_rule", req.repeat_rule)
                if repeat not in ("none", "hourly", "daily", "weekly"):
                    repeat = req.repeat_rule
                return PlanResponse(
                    title=str(parsed.get("title") or req.prompt[:56]).strip(),
                    description=str(parsed.get("description") or "").strip(),
                    repeat_rule=repeat,  # type: ignore[arg-type]
                    provider_used=f"{provider}:{model}",
                    steps=_normalize_steps(parsed.get("steps") or []),
                )
            except Exception:
                return _fallback_plan(req.prompt, req.repeat_rule)

    return _fallback_plan(req.prompt, req.repeat_rule)


async def test_provider_connection(
    provider: Optional[str] = None,
    api_key: Optional[str] = None,
    base_url: Optional[str] = None,
    model: Optional[str] = None,
) -> tuple[bool, str, str, str]:
    active = (provider or config.ai_provider or "gemini").lower()
    if active == "gemini":
        key = api_key or config.gemini_api_key
        mdl = model or config.gemini_model
        if not key:
            return False, "gemini", mdl, "No GEMINI_API_KEY configured (fallback planner is active)."
        try:
            await _call_gemini("Ping test: say ok in JSON steps", key, mdl)
            return True, "gemini", mdl, "Connected to Gemini API successfully."
        except Exception as exc:
            return False, "gemini", mdl, f"Gemini API error: {exc}"
    else:
        key = api_key or config.openai_api_key
        url = base_url or config.openai_base_url
        mdl = model or config.openai_model
        if not key:
            return False, active, mdl, "No OPENAI_API_KEY configured (fallback planner is active)."
        try:
            await _call_openai_compat("Ping test: say ok in JSON steps", key, url, mdl)
            return True, active, mdl, f"Connected to {url} successfully."
        except Exception as exc:
            return False, active, mdl, f"API error: {exc}"
