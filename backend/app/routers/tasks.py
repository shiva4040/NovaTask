from typing import Optional

from fastapi import APIRouter, HTTPException

from .. import database as db
from ..ai_planner import generate_plan
from ..models import (
    PlanRequest,
    PlanResponse,
    StepStatusUpdate,
    Task,
    TaskCreate,
    TaskRun,
    TaskUpdate,
)
from ..scheduler import execute_task_steps

router = APIRouter(prefix="/api/tasks", tags=["tasks"])


@router.get("", response_model=list[Task])
def get_tasks(status: Optional[str] = None) -> list[Task]:
    return db.list_tasks(status=status)


@router.post("", response_model=Task, status_code=201)
def create_task(payload: TaskCreate) -> Task:
    return db.create_task(payload)


@router.post("/plan", response_model=PlanResponse)
async def plan_task(payload: PlanRequest) -> PlanResponse:
    plan = await generate_plan(payload)
    if payload.create_immediately:
        created = db.create_task(
            TaskCreate(
                title=plan.title,
                description=plan.description,
                schedule_at=payload.schedule_at,
                repeat_rule=plan.repeat_rule,
                source_prompt=payload.prompt,
                steps=plan.steps,
            )
        )
        plan.created_task = created
    return plan


@router.get("/{task_id}", response_model=Task)
def get_task(task_id: str) -> Task:
    task = db.get_task(task_id)
    if not task:
        raise HTTPException(status_code=404, detail="Task not found")
    return task


@router.put("/{task_id}", response_model=Task)
def update_task(task_id: str, payload: TaskUpdate) -> Task:
    task = db.update_task(task_id, payload)
    if not task:
        raise HTTPException(status_code=404, detail="Task not found")
    return task


@router.delete("/{task_id}")
def delete_task(task_id: str) -> dict:
    if not db.delete_task(task_id):
        raise HTTPException(status_code=404, detail="Task not found")
    return {"deleted": True, "id": task_id}


@router.post("/{task_id}/run", response_model=Task)
async def run_task(task_id: str) -> Task:
    task = db.get_task(task_id)
    if not task:
        raise HTTPException(status_code=404, detail="Task not found")
    return await execute_task_steps(task, trigger="manual")


@router.post("/{task_id}/steps/{step_id}/status", response_model=Task)
def set_step_status(task_id: str, step_id: str, payload: StepStatusUpdate) -> Task:
    task = db.update_step_status(task_id, step_id, payload.status, payload.output)
    if not task:
        raise HTTPException(status_code=404, detail="Task or step not found")
    return task


@router.get("/{task_id}/runs", response_model=list[TaskRun])
def get_task_runs(task_id: str) -> list[TaskRun]:
    if not db.get_task(task_id):
        raise HTTPException(status_code=404, detail="Task not found")
    return db.list_runs(task_id)
