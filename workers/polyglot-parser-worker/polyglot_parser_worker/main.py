from __future__ import annotations

import os
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException

from polyglot_parser_worker.models import ParseRequest, ParseResponse
from polyglot_parser_worker.security import UnsafeInputError, disable_outbound_network_sockets
from polyglot_parser_worker.service import parse_repository_batch


@asynccontextmanager
async def lifespan(_app: FastAPI):
    if os.getenv("WORKER_DISABLE_OUTBOUND_SOCKETS", "true").lower() == "true":
        disable_outbound_network_sockets()
    yield


app = FastAPI(
    title="TERRA PRIME Polyglot Parser Worker",
    version="0.5.0",
    description=(
        "Isolated zero-egress static AST parser for Python (LibCST) "
        "and TypeScript/JavaScript (TS Compiler API)."
    ),
    lifespan=lifespan,
)


@app.get("/health")
def health() -> dict[str, str]:
    return {
        "status": "UP",
        "service": "polyglot-parser-worker",
        "version": "0.5.0",
    }


@app.post("/parse", response_model=ParseResponse)
def parse_files(request: ParseRequest) -> ParseResponse:
    try:
        return parse_repository_batch(request)
    except UnsafeInputError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
