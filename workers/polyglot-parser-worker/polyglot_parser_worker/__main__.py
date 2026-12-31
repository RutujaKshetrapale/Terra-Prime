from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from polyglot_parser_worker.models import ParseLimits, ParseRequest, SourceFileInput
from polyglot_parser_worker.security import (
    UnsafeInputError,
    disable_outbound_network_sockets,
    safe_resolve_within_workspace,
)
from polyglot_parser_worker.service import parse_repository_batch


def _load_from_workspace(workspace_dir: Path, repository_id: str, commit_sha: str) -> ParseRequest:
    limits = ParseLimits()
    files: list[SourceFileInput] = []
    root_real = workspace_dir.resolve(strict=True)
    for item in sorted(root_real.rglob("*")):
        if item.is_dir():
            continue
        rel = item.relative_to(root_real).as_posix()
        resolved = safe_resolve_within_workspace(root_real, rel)
        raw_bytes = resolved.read_bytes()
        if len(raw_bytes) > limits.max_file_bytes:
            raise UnsafeInputError(f"File {rel} exceeds max_file_bytes {limits.max_file_bytes}")
        files.append(SourceFileInput(path=rel, content=raw_bytes.decode("utf-8", errors="replace")))
        if len(files) >= limits.max_files:
            break
    return ParseRequest(
        repository_id=repository_id, commit_sha=commit_sha, files=files, limits=limits
    )


def main() -> int:
    disable_outbound_network_sockets()

    parser = argparse.ArgumentParser(description="TERRA PRIME Isolated Polyglot Parser Worker CLI")
    parser.add_argument("--workspace-dir", type=Path, default=None)
    parser.add_argument("--repository-id", type=str, default="workspace-repo")
    parser.add_argument("--commit-sha", type=str, default="0000000")
    args = parser.parse_args()

    try:
        if args.workspace_dir is not None:
            request = _load_from_workspace(args.workspace_dir, args.repository_id, args.commit_sha)
        else:
            raw = sys.stdin.read()
            request = ParseRequest.model_validate_json(raw)
        response = parse_repository_batch(request)
        sys.stdout.write(response.model_dump_json())
        return 0
    except UnsafeInputError as exc:
        sys.stderr.write(json.dumps({"error": "UNSAFE_INPUT", "detail": str(exc)}))
        return 2
    except Exception as exc:
        sys.stderr.write(json.dumps({"error": "WORKER_FAILURE", "detail": str(exc)}))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
