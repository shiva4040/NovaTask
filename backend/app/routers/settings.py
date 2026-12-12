from fastapi import APIRouter

from ..ai_planner import test_provider_connection
from ..config import config
from ..models import ConnectionTestRequest, ConnectionTestResponse, ProviderSettings

router = APIRouter(prefix="/api/settings", tags=["settings"])


@router.get("", response_model=ProviderSettings)
def get_settings() -> ProviderSettings:
    provider = config.ai_provider if config.ai_provider in ("gemini", "openai", "custom") else "gemini"
    return ProviderSettings(
        ai_provider=provider,  # type: ignore[arg-type]
        gemini_model=config.gemini_model,
        openai_base_url=config.openai_base_url,
        openai_model=config.openai_model,
        key_configured=config.active_key_configured(),
        auth_enabled=bool(config.api_token),
        scheduler_interval_seconds=config.scheduler_interval_seconds,
    )


@router.post("/test", response_model=ConnectionTestResponse)
async def test_connection(payload: ConnectionTestRequest) -> ConnectionTestResponse:
    ok, provider, model, message = await test_provider_connection(
        provider=payload.provider,
        api_key=payload.api_key,
        base_url=payload.base_url,
        model=payload.model,
    )
    return ConnectionTestResponse(ok=ok, provider=provider, model=model, message=message)
