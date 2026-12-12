import asyncio
from datetime import datetime, timedelta, timezone

import httpx

from . import database as db
from .config import config
from .models import Task, TaskUpdate


def compute_next_schedule(current_iso: str, repeat_rule: str) -> str | None:
    try:
        dt = datetime.fromisoformat(current_iso.replace("Z", "+00:00"))
    except ValueError:
        return None
    if repeat_rule == "hourly":
        return (dt + timedelta(hours=1)).isoformat()
    if repeat_rule == "daily":
        return (dt + timedelta(days=1)).isoformat()
    if repeat_rule == "weekly":
        return (dt + timedelta(weeks=1)).isoformat()
    return None


async def execute_task_steps(task: Task, trigger: str = "manual") -> Task:
    db.update_task(task.id, TaskUpdate(status="running"))
    outputs: list[str] = []
    any_failed = False

    for step in task.steps:
        db.update_step_status(task.id, step.id, "running", "Executing...")
        try:
            if step.action_type == "http_request" and step.target.startswith(("http://", "https://")):
                method = str(step.payload.get("method", "GET")).upper()
                async with httpx.AsyncClient(timeout=15.0) as client:
                    resp = await client.request(method, step.target, json=step.payload.get("body"))
                out = f"HTTP {resp.status_code}: {resp.text[:240]}"
            elif step.action_type == "wait":
                secs = min(float(step.payload.get("seconds", 0.2)), 5.0)
                await asyncio.sleep(secs)
                out = f"Waited {secs:.1f}s"
            else:
                out = f"Dispatched [{step.action_type}] -> {step.target or step.title}"
            db.update_step_status(task.id, step.id, "completed", out)
            outputs.append(f"✓ {step.title}")
        except Exception as exc:
            any_failed = True
            db.update_step_status(task.id, step.id, "failed", str(exc))
            outputs.append(f"✗ {step.title}: {exc}")

    final_status = "failed" if any_failed else "completed"
    next_schedule = (
        compute_next_schedule(task.schedule_at, task.repeat_rule)
        if task.schedule_at and task.repeat_rule != "none"
        else None
    )
    if next_schedule and not any_failed:
        db.update_task(task.id, TaskUpdate(status="scheduled", schedule_at=next_schedule))
    else:
        db.update_task(task.id, TaskUpdate(status=final_status))

    db.record_run(task.id, trigger, final_status, " | ".join(outputs) or "No steps")
    return db.get_task(task.id) or task


async def scheduler_loop(stop_event: asyncio.Event) -> None:
    while not stop_event.is_set():
        try:
            now = datetime.now(timezone.utc)
            for task in db.list_tasks(status="scheduled"):
                if not task.schedule_at:
                    continue
                try:
                    due = datetime.fromisoformat(task.schedule_at.replace("Z", "+00:00"))
                    if due.tzinfo is None:
                        due = due.replace(tzinfo=timezone.utc)
                    if due <= now:
                        await execute_task_steps(task, trigger="scheduler")
                except ValueError:
                    continue
        except Exception:
            pass
        try:
            await asyncio.wait_for(stop_event.wait(), timeout=config.scheduler_interval_seconds)
        except asyncio.TimeoutError:
            continue
