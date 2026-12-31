from __future__ import annotations

from polyglot_parser_worker.models import (
    ExtractionWarning,
    FileExtractionResult,
    ParseRequest,
    ParseResponse,
    SourceFileInput,
)
from polyglot_parser_worker.python_extractor import extract_python_file
from polyglot_parser_worker.security import (
    detect_language,
    is_ignored_path,
    sha256_text,
    validate_batch_limits,
    validate_relative_path,
)
from polyglot_parser_worker.ts_runner import extract_typescript_batch


def parse_repository_batch(request: ParseRequest) -> ParseResponse:
    validate_batch_limits(request.files, request.limits)

    file_results: list[FileExtractionResult] = []
    ts_files: list[SourceFileInput] = []
    global_warnings: list[ExtractionWarning] = []

    for item in request.files:
        norm_path = validate_relative_path(item.path)
        clean_item = SourceFileInput(path=norm_path, content=item.content, blob_sha=item.blob_sha)

        if is_ignored_path(norm_path):
            file_results.append(
                FileExtractionResult(
                    file_path=norm_path,
                    language="UNKNOWN",
                    content_sha256=sha256_text(item.content),
                    status="UNSUPPORTED",
                    parser_name="polyglot-parser-worker",
                    parser_version="0.5.0",
                    warnings=[
                        ExtractionWarning(
                            file_path=norm_path,
                            line=1,
                            code="IGNORED_PATH",
                            message="File matches built-in exclusion pattern",
                            severity="INFO",
                        )
                    ],
                )
            )
            continue

        lang = detect_language(norm_path)
        if lang == "PYTHON":
            file_results.append(extract_python_file(norm_path, item.content))
        elif lang in ("TYPESCRIPT", "JAVASCRIPT"):
            ts_files.append(clean_item)
        else:
            file_results.append(
                FileExtractionResult(
                    file_path=norm_path,
                    language="UNKNOWN",
                    content_sha256=sha256_text(item.content),
                    status="UNSUPPORTED",
                    parser_name="polyglot-parser-worker",
                    parser_version="0.5.0",
                    warnings=[
                        ExtractionWarning(
                            file_path=norm_path,
                            line=1,
                            code="UNSUPPORTED_EXTENSION",
                            message=f"Unsupported file extension for polyglot worker: {norm_path}",
                            severity="INFO",
                        )
                    ],
                )
            )

    if ts_files:
        ts_results = extract_typescript_batch(
            ts_files, timeout_seconds=request.limits.timeout_seconds
        )
        file_results.extend(ts_results)

    file_results.sort(key=lambda r: r.file_path)

    files_parsed = sum(1 for r in file_results if r.status == "PARSED")
    files_unsupported = sum(1 for r in file_results if r.status == "UNSUPPORTED")
    files_failed = sum(1 for r in file_results if r.status == "FAILED")

    for r in file_results:
        global_warnings.extend(r.warnings)

    return ParseResponse(
        repository_id=request.repository_id,
        commit_sha=request.commit_sha,
        files_received=len(request.files),
        files_parsed=files_parsed,
        files_unsupported=files_unsupported,
        files_failed=files_failed,
        file_results=file_results,
        warnings=global_warnings,
    )
