from __future__ import annotations

import hashlib
import os
import posixpath
import re
import socket
from pathlib import Path

from polyglot_parser_worker.models import LanguageType, ParseLimits, SourceFileInput

ALLOWED_PYTHON_EXTENSIONS = {".py"}
ALLOWED_TS_EXTENSIONS = {".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs"}
IGNORED_PATH_SEGMENTS = {
    "node_modules",
    ".git",
    "target",
    "build",
    ".venv",
    "venv",
    "dist",
    "__pycache__",
}
CONTROL_CHAR_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


class UnsafeInputError(ValueError):
    """Raised when untrusted input violates path, size, or resource limits."""


def validate_relative_path(raw_path: str) -> str:
    if not raw_path or "\x00" in raw_path:
        raise UnsafeInputError("Invalid file path: empty or contains NUL byte")
    if raw_path.startswith("/") or raw_path.startswith("\\") or re.match(r"^[A-Za-z]:", raw_path):
        raise UnsafeInputError(f"Absolute file paths are not allowed: {raw_path}")

    unix_path = raw_path.replace("\\", "/")
    normalized = posixpath.normpath(unix_path)
    if normalized in ("", ".") or normalized.startswith("../") or normalized == "..":
        raise UnsafeInputError(f"Path traversal detected: {raw_path}")

    parts = [p for p in normalized.split("/") if p]
    if any(part in ("..", ".") for part in parts):
        raise UnsafeInputError(f"Path traversal segment detected: {raw_path}")
    return normalized


def is_ignored_path(normalized_path: str) -> bool:
    parts = normalized_path.split("/")
    if any(part in IGNORED_PATH_SEGMENTS for part in parts):
        return True
    lower = normalized_path.lower()
    return lower.endswith(".min.js") or lower.endswith(".d.ts")


def detect_language(normalized_path: str) -> LanguageType:
    lower = normalized_path.lower()
    ext = posixpath.splitext(lower)[1]
    if ext in ALLOWED_PYTHON_EXTENSIONS:
        return "PYTHON"
    if ext in (".ts", ".tsx"):
        return "TYPESCRIPT"
    if ext in (".js", ".jsx", ".mjs", ".cjs"):
        return "JAVASCRIPT"
    return "UNKNOWN"


def validate_batch_limits(files: list[SourceFileInput], limits: ParseLimits) -> None:
    if len(files) > limits.max_files:
        raise UnsafeInputError(
            f"File count {len(files)} exceeds worker limit {limits.max_files}"
        )
    total_bytes = 0
    for item in files:
        validate_relative_path(item.path)
        size = len(item.content.encode("utf-8", errors="replace"))
        if size > limits.max_file_bytes:
            raise UnsafeInputError(
                f"File {item.path} ({size} bytes) exceeds max_file_bytes {limits.max_file_bytes}"
            )
        total_bytes += size
        if total_bytes > limits.max_total_bytes:
            raise UnsafeInputError(
                f"Total batch payload exceeds max_total_bytes {limits.max_total_bytes}"
            )


def safe_resolve_within_workspace(workspace_root: Path, relative_path: str) -> Path:
    normalized = validate_relative_path(relative_path)
    root_real = workspace_root.resolve(strict=True)
    candidate = (root_real / normalized).resolve(strict=False)
    try:
        candidate.relative_to(root_real)
    except ValueError as exc:
        raise UnsafeInputError(f"Path escapes workspace root: {relative_path}") from exc
    if candidate.is_symlink():
        target = candidate.resolve(strict=False)
        try:
            target.relative_to(root_real)
        except ValueError as exc:
            raise UnsafeInputError(f"Symlink escapes workspace root: {relative_path}") from exc
    return candidate


def sha256_text(content: str) -> str:
    return hashlib.sha256(content.encode("utf-8")).hexdigest()


def sanitize_untrusted_text(value: str, max_len: int = 300) -> str:
    cleaned = CONTROL_CHAR_RE.sub(" ", value).strip()
    if len(cleaned) > max_len:
        return cleaned[: max_len - 3] + "..."
    return cleaned


def build_sanitized_subprocess_env() -> dict[str, str]:
    """Build a minimal subprocess environment with zero cloud/app secrets."""
    allowed_keys = ("PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "NODE_OPTIONS")
    env: dict[str, str] = {}
    for key in allowed_keys:
        val = os.environ.get(key)
        if val:
            env[key] = val
    env["NO_COLOR"] = "1"
    return env


def disable_outbound_network_sockets() -> None:
    """
    Defense-in-depth in-process guard blocking outbound socket creation during
    worker parsing (alongside container NetworkPolicy / internal-only Docker network).
    """

    class NetworkDisabledError(PermissionError):
        pass

    def _blocked_socket(*_args: object, **_kwargs: object) -> object:
        raise NetworkDisabledError(
            "Outbound network access is disabled inside polyglot-parser-worker"
        )

    socket.socket = _blocked_socket  # type: ignore[misc]
    socket.create_connection = _blocked_socket  # type: ignore[assignment]
