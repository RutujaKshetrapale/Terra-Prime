import logging
import os
import uuid
from datetime import UTC, datetime
from typing import Literal

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from opentelemetry import trace
from opentelemetry.sdk.trace import TracerProvider
from pydantic import BaseModel

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s - %(message)s",
)
logger = logging.getLogger("ai-orchestrator-service")

trace.set_tracer_provider(TracerProvider())
tracer = trace.get_tracer("terra-prime.ai-orchestrator")


class HealthResponse(BaseModel):
    status: Literal["UP"]
    service: str
    ai_provider: str
    stage: str


class AiStatusResponse(BaseModel):
    service: str
    status: Literal["UP"]
    stage: str
    ai_provider: str
    vertex_required_locally: bool
    correlation_id: str
    timestamp: str


app = FastAPI(
    title="TERRA PRIME AI Orchestrator Service",
    version="0.1.0-stage1",
    description="Stage 1 FastAPI foundation with mock AI mode and OpenTelemetry tracing.",
)


@app.middleware("http")
async def correlation_id_middleware(request: Request, call_next):
    correlation_id = request.headers.get("X-Correlation-Id") or str(uuid.uuid4())
    request.state.correlation_id = correlation_id
    with tracer.start_as_current_span(f"{request.method} {request.url.path}") as span:
        span.set_attribute("terra_prime.correlation_id", correlation_id)
        response = await call_next(request)
    response.headers["X-Correlation-Id"] = correlation_id
    return response


@app.exception_handler(Exception)
async def problem_detail_exception_handler(request: Request, exc: Exception):
    correlation_id = getattr(request.state, "correlation_id", str(uuid.uuid4()))
    logger.exception("Unhandled error correlationId=%s", correlation_id)
    return JSONResponse(
        status_code=500,
        media_type="application/problem+json",
        content={
            "type": "https://terraprime.dev/errors/internal-error",
            "title": "Internal Server Error",
            "status": 500,
            "detail": "An unexpected error occurred.",
            "instance": str(request.url.path),
            "correlationId": correlation_id,
        },
    )


def get_ai_provider() -> str:
    return os.getenv("AI_PROVIDER", "mock")


@app.get("/health", response_model=HealthResponse, tags=["Health"])
async def health() -> HealthResponse:
    return HealthResponse(
        status="UP",
        service="ai-orchestrator-service",
        ai_provider=get_ai_provider(),
        stage="stage-1-foundation",
    )


@app.get("/api/v1/ai/status", response_model=AiStatusResponse, tags=["System"])
async def ai_status(request: Request) -> AiStatusResponse:
    provider = get_ai_provider()
    return AiStatusResponse(
        service="ai-orchestrator-service",
        status="UP",
        stage="stage-1-foundation",
        ai_provider=provider,
        vertex_required_locally=(provider != "mock"),
        correlation_id=request.state.correlation_id,
        timestamp=datetime.now(UTC).isoformat(),
    )
