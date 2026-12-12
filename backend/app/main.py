import asyncio
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.middleware.cors import CORSMiddleware

from . import database as db
from .config import config
from .routers import agent, settings, tasks
from .scheduler import scheduler_loop


async def verify_token(x_api_token: str | None = Header(default=None)) -> None:
    if config.api_token and x_api_token != config.api_token:
        raise HTTPException(status_code=401, detail="Invalid or missing X-API-Token")


@asynccontextmanager
async def lifespan(app: FastAPI):
    db.init_db()
    stop_event = asyncio.Event()
    scheduler_task = asyncio.create_task(scheduler_loop(stop_event))
    try:
        yield
    finally:
        stop_event.set()
        scheduler_task.cancel()
        try:
            await scheduler_task
        except asyncio.CancelledError:
            pass


app = FastAPI(
    title="NovaTask-API",
    version="1.0.0",
    description="100% API-driven AI task scheduling and ReAct step-wise device execution backend.",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/api/health")
def health() -> dict:
    return {
        "status": "ok",
        "service": "NovaTask-API",
        "version": "1.0.0",
        "provider": config.ai_provider,
        "key_configured": config.active_key_configured(),
        "auth_enabled": bool(config.api_token),
    }


app.include_router(tasks.router, dependencies=[Depends(verify_token)])
app.include_router(agent.router, dependencies=[Depends(verify_token)])
app.include_router(settings.router, dependencies=[Depends(verify_token)])
