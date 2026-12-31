from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

ConfidenceLevel = Literal["HIGH", "MEDIUM", "LOW"]
FileParseStatus = Literal["PARSED", "UNSUPPORTED", "FAILED"]
LanguageType = Literal["PYTHON", "TYPESCRIPT", "JAVASCRIPT", "OPENAPI", "UNKNOWN"]
ParamLocation = Literal["PATH", "QUERY", "HEADER", "BODY"]
WarningSeverity = Literal["INFO", "WARNING", "ERROR"]


class SourceFileInput(BaseModel):
    path: str = Field(min_length=1, max_length=1000)
    content: str = Field(max_length=2_097_152)
    blob_sha: str | None = Field(default=None, max_length=128)


class ParseLimits(BaseModel):
    max_files: int = Field(default=500, ge=1, le=5000)
    max_file_bytes: int = Field(default=2_097_152, ge=1024, le=2_097_152)
    max_total_bytes: int = Field(default=20_971_520, ge=1024, le=52_428_800)
    timeout_seconds: int = Field(default=30, ge=1, le=180)


class ParseRequest(BaseModel):
    repository_id: str = Field(min_length=1, max_length=128)
    commit_sha: str = Field(min_length=1, max_length=64)
    files: list[SourceFileInput] = Field(default_factory=list, max_length=5000)
    limits: ParseLimits = Field(default_factory=ParseLimits)


class DtoProperty(BaseModel):
    name: str
    type: str
    required: bool = True
    constraints: list[str] = Field(default_factory=list)


class ExtractedDtoSchema(BaseModel):
    name: str
    file_path: str
    line: int = 1
    language: LanguageType
    properties: list[DtoProperty] = Field(default_factory=list)


class EndpointParameter(BaseModel):
    name: str
    location: ParamLocation
    type: str = "string"
    required: bool = True


class ExtractedEndpoint(BaseModel):
    file_path: str
    line: int = 1
    end_line: int = 1
    language: LanguageType
    controller_or_router: str
    symbol_name: str
    http_method: str
    route_template: str
    request_dto: str | None = None
    response_dto: str | None = None
    parameters: list[EndpointParameter] = Field(default_factory=list)
    confidence: ConfidenceLevel = "HIGH"
    confidence_score: float = 0.85
    parser_name: str
    parser_version: str
    warnings: list[str] = Field(default_factory=list)


class ExtractedCallSite(BaseModel):
    file_path: str
    line: int = 1
    language: LanguageType
    symbol_name: str
    client_library: str
    http_method: str
    target_url_or_path: str
    resolved_host_hint: str | None = None
    confidence: ConfidenceLevel = "MEDIUM"
    confidence_score: float = 0.60
    parser_name: str
    parser_version: str
    warnings: list[str] = Field(default_factory=list)


class ExtractionWarning(BaseModel):
    file_path: str
    line: int = 1
    code: str
    message: str
    severity: WarningSeverity = "WARNING"


class FileExtractionResult(BaseModel):
    file_path: str
    language: LanguageType
    content_sha256: str
    status: FileParseStatus
    parser_name: str
    parser_version: str
    endpoints: list[ExtractedEndpoint] = Field(default_factory=list)
    dtos: list[ExtractedDtoSchema] = Field(default_factory=list)
    call_sites: list[ExtractedCallSite] = Field(default_factory=list)
    warnings: list[ExtractionWarning] = Field(default_factory=list)


class ParseResponse(BaseModel):
    repository_id: str
    commit_sha: str
    parser_name: str = "polyglot-parser-worker"
    parser_version: str = "0.5.0"
    files_received: int
    files_parsed: int
    files_unsupported: int
    files_failed: int
    file_results: list[FileExtractionResult] = Field(default_factory=list)
    warnings: list[ExtractionWarning] = Field(default_factory=list)
