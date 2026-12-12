from typing import Any, Literal, Optional
from pydantic import BaseModel, Field

StepAction = Literal[
    "notify",
    "open_app",
    "http_request",
    "wait",
    "note",
    "tap_hint",
    "input_text",
]

StepStatus = Literal["pending", "running", "completed", "failed", "skipped"]
TaskStatus = Literal["scheduled", "ready", "running", "completed", "failed", "paused"]
RepeatRule = Literal["none", "hourly", "daily", "weekly"]
AIProvider = Literal["gemini", "openai", "custom"]


class TaskStepCreate(BaseModel):
    order_index: int = 0
    title: str
    action_type: StepAction = "note"
    target: str = ""
    payload: dict[str, Any] = Field(default_factory=dict)


class TaskStep(TaskStepCreate):
    id: str
    task_id: str
    status: StepStatus = "pending"
    output: str = ""
    updated_at: str


class TaskCreate(BaseModel):
    title: str = Field(..., min_length=1, max_length=200)
    description: str = ""
    schedule_at: Optional[str] = None
    repeat_rule: RepeatRule = "none"
    source_prompt: str = ""
    steps: list[TaskStepCreate] = Field(default_factory=list)


class TaskUpdate(BaseModel):
    title: Optional[str] = None
    description: Optional[str] = None
    status: Optional[TaskStatus] = None
    schedule_at: Optional[str] = None
    repeat_rule: Optional[RepeatRule] = None


class Task(BaseModel):
    id: str
    title: str
    description: str
    status: TaskStatus
    schedule_at: Optional[str]
    repeat_rule: RepeatRule
    source_prompt: str
    last_run_at: Optional[str]
    created_at: str
    updated_at: str
    steps: list[TaskStep] = Field(default_factory=list)


class StepStatusUpdate(BaseModel):
    status: StepStatus
    output: str = ""


class PlanRequest(BaseModel):
    prompt: str = Field(..., min_length=2, max_length=2000)
    schedule_at: Optional[str] = None
    repeat_rule: RepeatRule = "none"
    create_immediately: bool = False
    provider: Optional[AIProvider] = None
    api_key: Optional[str] = None
    base_url: Optional[str] = None
    model: Optional[str] = None


class PlanResponse(BaseModel):
    title: str
    description: str
    repeat_rule: RepeatRule
    provider_used: str
    steps: list[TaskStepCreate]
    created_task: Optional[Task] = None


class TaskRun(BaseModel):
    id: str
    task_id: str
    trigger: str
    status: str
    summary: str
    started_at: str
    finished_at: Optional[str]


class ProviderSettings(BaseModel):
    ai_provider: AIProvider
    gemini_model: str
    openai_base_url: str
    openai_model: str
    key_configured: bool
    auth_enabled: bool
    scheduler_interval_seconds: int


class ConnectionTestRequest(BaseModel):
    provider: Optional[AIProvider] = None
    api_key: Optional[str] = None
    base_url: Optional[str] = None
    model: Optional[str] = None


class ConnectionTestResponse(BaseModel):
    ok: bool
    provider: str
    model: str
    message: str
