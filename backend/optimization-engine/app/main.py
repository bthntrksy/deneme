from fastapi import FastAPI

from app.api.v1.discovery import router as discovery_router
from app.api.v1.finance import router as finance_router
from app.api.v1.routing import router as routing_router
from app.core.config import settings
from app.core.key_rotator import llm_key_rotator

app = FastAPI(
    title=settings.app_name,
    version="1.0.0",
    docs_url="/docs",
    redoc_url="/redoc",
)

app.include_router(discovery_router, prefix="/internal/v1")
app.include_router(finance_router, prefix="/internal/v1")
app.include_router(routing_router, prefix="/internal/v1")


@app.get("/health", tags=["Health"])
@app.get("/internal/v1/health", tags=["Health"])
async def health_check():
    return {
        "status": "UP",
        "service": "optimization-engine",
        "environment": settings.environment,
        "configured_llm_keys": len(settings.parsed_llm_keys),
        "llm_key_usage": llm_key_rotator.get_status(),
    }