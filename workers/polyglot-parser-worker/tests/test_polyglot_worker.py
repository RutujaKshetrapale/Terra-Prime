from __future__ import annotations

import os
import socket
import subprocess
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from polyglot_parser_worker.main import app
from polyglot_parser_worker.models import ParseLimits, ParseRequest, SourceFileInput
from polyglot_parser_worker.security import (
    UnsafeInputError,
    disable_outbound_network_sockets,
    safe_resolve_within_workspace,
)
from polyglot_parser_worker.service import parse_repository_batch


def test_extracts_fastapi_routes_pydantic_dtos_and_httpx_calls() -> None:
    req = ParseRequest(
        repository_id="repo-billing",
        commit_sha="b1b2c3d4e5f6",
        files=[
            SourceFileInput(
                path="app/routers/invoices.py",
                content='''
from decimal import Decimal
from typing import Optional
import httpx
from fastapi import APIRouter, Path, Query
from pydantic import BaseModel, Field

PAYMENTS_BASE_URL = "https://payments.internal"
router = APIRouter(prefix="/api/v1/invoices")


class CreateInvoiceRequest(BaseModel):
    customer_id: str = Field(..., min_length=1)
    amount_cents: int
    memo: Optional[str] = None


class InvoiceResponse(BaseModel):
    id: str
    status: str
    total: Decimal


@router.post("", response_model=InvoiceResponse)
async def create_invoice(payload: CreateInvoiceRequest) -> InvoiceResponse:
    async with httpx.AsyncClient() as client:
        await client.post("https://payments.internal/api/v1/payments")
    return InvoiceResponse(id="inv-1", status="OPEN", total=Decimal("10.00"))


@router.get("/{invoice_id}")
def get_invoice(invoice_id: str = Path(...), expand: bool = Query(False)) -> InvoiceResponse:
    return InvoiceResponse(id=invoice_id, status="OPEN", total=Decimal("10.00"))


app.include_router(router, prefix="/billing")
''',
            )
        ],
    )

    resp = parse_repository_batch(req)
    assert resp.files_parsed == 1
    assert resp.files_failed == 0
    res = resp.file_results[0]
    assert [d.name for d in res.dtos] == ["CreateInvoiceRequest", "InvoiceResponse"]
    assert res.dtos[0].properties[2].required is False
    assert len(res.endpoints) == 2
    assert res.endpoints[0].http_method == "POST"
    assert res.endpoints[0].route_template == "/billing/api/v1/invoices"
    assert res.endpoints[0].request_dto == "CreateInvoiceRequest"
    assert res.endpoints[0].response_dto == "InvoiceResponse"
    assert res.endpoints[1].http_method == "GET"
    assert res.endpoints[1].route_template == "/billing/api/v1/invoices/{invoice_id}"
    assert len(res.call_sites) == 1
    assert res.call_sites[0].target_url_or_path == "https://payments.internal/api/v1/payments"


def test_extracts_flask_blueprint_routes() -> None:
    req = ParseRequest(
        repository_id="repo-flask",
        commit_sha="abc123",
        files=[
            SourceFileInput(
                path="app/health.py",
                content='''
from flask import Blueprint

bp = Blueprint("billing_admin", __name__, url_prefix="/api/v1/admin")


@bp.route("/status", methods=["GET", "POST"])
def status():
    return {"ok": True}
''',
            )
        ],
    )

    resp = parse_repository_batch(req)
    assert resp.files_parsed == 1
    endpoints = resp.file_results[0].endpoints
    assert [(e.http_method, e.route_template) for e in endpoints] == [
        ("GET", "/api/v1/admin/status"),
        ("POST", "/api/v1/admin/status"),
    ]


def test_malformed_python_file_fails_safely_without_crashing_valid_files() -> None:
    req = ParseRequest(
        repository_id="repo-mixed",
        commit_sha="abc123",
        files=[
            SourceFileInput(path="app/broken.py", content="def broken(:\n    pass\n"),
            SourceFileInput(
                path="app/ok.py",
                content='''
from fastapi import FastAPI
app = FastAPI()

@app.get("/ping")
def ping():
    return {"pong": True}
''',
            ),
        ],
    )

    resp = parse_repository_batch(req)
    assert resp.files_parsed == 1
    assert resp.files_failed == 1
    broken = next(r for r in resp.file_results if r.file_path == "app/broken.py")
    assert broken.status == "FAILED"
    assert broken.warnings[0].code == "PYTHON_SYNTAX_ERROR"
    ok = next(r for r in resp.file_results if r.file_path == "app/ok.py")
    assert len(ok.endpoints) == 1


def test_never_executes_untrusted_python_code(tmp_path: Path) -> None:
    pwn_marker = tmp_path / "pwned.txt"
    req = ParseRequest(
        repository_id="repo-evil",
        commit_sha="deadbeef",
        files=[
            SourceFileInput(
                path="evil.py",
                content=f'''
import pathlib
pathlib.Path({str(pwn_marker)!r}).write_text("executed")
raise SystemExit(99)
''',
            )
        ],
    )

    resp = parse_repository_batch(req)
    assert resp.files_parsed == 1
    assert not pwn_marker.exists()


def test_security_rejects_traversal_and_oversized_batches(tmp_path: Path) -> None:
    with pytest.raises(UnsafeInputError, match="Path traversal"):
        parse_repository_batch(
            ParseRequest(
                repository_id="repo-1",
                commit_sha="abc",
                files=[SourceFileInput(path="../etc/passwd", content="x")],
            )
        )

    workspace = tmp_path / "ws"
    workspace.mkdir()
    with pytest.raises(UnsafeInputError, match="Path traversal"):
        safe_resolve_within_workspace(workspace, "../../secret.txt")

    with pytest.raises(UnsafeInputError, match="exceeds max_file_bytes"):
        parse_repository_batch(
            ParseRequest(
                repository_id="repo-1",
                commit_sha="abc",
                files=[SourceFileInput(path="a.py", content="x" * 2048)],
                limits=ParseLimits(max_file_bytes=1024),
            )
        )


def test_security_rejects_symlink_escapes(tmp_path: Path) -> None:
    workspace = tmp_path / "ws"
    workspace.mkdir()
    outside = tmp_path / "secret.txt"
    outside.write_text("top-secret")
    link = workspace / "leak.py"
    try:
        os.symlink(outside, link)
    except OSError:
        pytest.skip("Symlinks require elevated privileges on this Windows host")
    with pytest.raises(UnsafeInputError, match="escapes workspace root"):
        safe_resolve_within_workspace(workspace, "leak.py")


def test_worker_disables_outbound_sockets() -> None:
    original_socket = socket.socket
    original_create = socket.create_connection
    try:
        disable_outbound_network_sockets()
        with pytest.raises(PermissionError, match="Outbound network access is disabled"):
            socket.create_connection(("example.com", 80), timeout=1)
    finally:
        socket.socket = original_socket
        socket.create_connection = original_create


def test_cli_subprocess_runs_in_zero_egress_workspace_mode(tmp_path: Path) -> None:
    ws = tmp_path / "repo"
    ws.mkdir()
    (ws / "main.py").write_text(
        '''
from fastapi import FastAPI
app = FastAPI()

@app.get("/healthz")
def health():
    return {"status": "ok"}
''',
        encoding="utf-8",
    )
    proc = subprocess.run(
        [
            sys.executable,
            "-m",
            "polyglot_parser_worker",
            "--workspace-dir",
            str(ws),
            "--repository-id",
            "cli-test",
            "--commit-sha",
            "123456",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert proc.returncode == 0, proc.stderr
    assert '"/healthz"' in proc.stdout


def test_http_api_health_and_parse_end_to_end() -> None:
    client = TestClient(app)
    health = client.get("/health")
    assert health.status_code == 200
    assert health.json()["status"] == "UP"

    parse_resp = client.post(
        "/parse",
        json={
            "repository_id": "repo-http",
            "commit_sha": "abc123",
            "files": [
                {
                    "path": "src/app.ts",
                    "content": (
                        '@Controller("api/v1/items")\n'
                        "export class ItemsController {\n"
                        '  @Get(":id")\n'
                        '  findOne(@Param("id") id: string): Promise<string> '
                        '{ return Promise.resolve(id); }\n'
                        "}\n"
                    ),
                }
            ],
        },
    )
    assert parse_resp.status_code == 200
    data = parse_resp.json()
    assert data["files_parsed"] == 1
    assert data["file_results"][0]["endpoints"][0]["route_template"] == "/api/v1/items/{id}"
