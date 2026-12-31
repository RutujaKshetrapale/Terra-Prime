from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

from polyglot_parser_worker.models import (
    ExtractionWarning,
    FileExtractionResult,
    SourceFileInput,
)
from polyglot_parser_worker.security import (
    build_sanitized_subprocess_env,
    detect_language,
    sanitize_untrusted_text,
    sha256_text,
)

NODE_SCRIPT_PATH = Path(__file__).resolve().parent.parent / "node" / "ts_extractor.mjs"
MAX_STDOUT_BYTES = 15 * 1024 * 1024


def extract_typescript_batch(
    files: list[SourceFileInput],
    timeout_seconds: int = 30,
) -> list[FileExtractionResult]:
    if not files:
        return []

    node_bin = shutil.which("node")
    if not node_bin or not NODE_SCRIPT_PATH.exists():
        return [
            FileExtractionResult(
                file_path=item.path,
                language=detect_language(item.path),
                content_sha256=sha256_text(item.content),
                status="FAILED",
                parser_name="typescript-compiler-api",
                parser_version="unavailable",
                warnings=[
                    ExtractionWarning(
                        file_path=item.path,
                        line=1,
                        code="NODE_RUNTIME_UNAVAILABLE",
                        message=(
                            "Node.js runtime or ts_extractor.mjs unavailable "
                            "for TypeScript extraction"
                        ),
                        severity="ERROR",
                    )
                ],
            )
            for item in files
        ]

    payload = json.dumps({"files": [{"path": f.path, "content": f.content} for f in files]})
    try:
        proc = subprocess.run(
            [node_bin, str(NODE_SCRIPT_PATH)],
            input=payload.encode("utf-8"),
            capture_output=True,
            timeout=timeout_seconds,
            env=build_sanitized_subprocess_env(),
            check=False,
        )
    except subprocess.TimeoutExpired:
        return [
            FileExtractionResult(
                file_path=item.path,
                language=detect_language(item.path),
                content_sha256=sha256_text(item.content),
                status="FAILED",
                parser_name="typescript-compiler-api",
                parser_version="timeout",
                warnings=[
                    ExtractionWarning(
                        file_path=item.path,
                        line=1,
                        code="TS_WORKER_TIMEOUT",
                        message=f"TypeScript extraction exceeded timeout of {timeout_seconds}s",
                        severity="ERROR",
                    )
                ],
            )
            for item in files
        ]

    if proc.returncode != 0 or len(proc.stdout) > MAX_STDOUT_BYTES:
        err_msg = sanitize_untrusted_text(proc.stderr.decode("utf-8", errors="replace"), 240)
        return [
            FileExtractionResult(
                file_path=item.path,
                language=detect_language(item.path),
                content_sha256=sha256_text(item.content),
                status="FAILED",
                parser_name="typescript-compiler-api",
                parser_version="error",
                warnings=[
                    ExtractionWarning(
                        file_path=item.path,
                        line=1,
                        code="TS_WORKER_PROCESS_ERROR",
                        message=err_msg or f"Node TS extractor exited with code {proc.returncode}",
                        severity="ERROR",
                    )
                ],
            )
            for item in files
        ]

    parsed = json.loads(proc.stdout.decode("utf-8"))
    raw_results = parsed.get("file_results", [])
    return [FileExtractionResult.model_validate(item) for item in raw_results]
