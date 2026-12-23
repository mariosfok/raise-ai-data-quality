"""FastAPI entrypoint for the RAISE AI Data Quality Agent."""

from __future__ import annotations

import asyncio
import csv
import io
import json
import logging
from typing import Any, Literal

import pandas as pd
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from openai import OpenAIError, RateLimitError
from pydantic import BaseModel, Field

from config import settings
from services.assessment import run_assessment
from services.llm_client import ask_llm
from services.schema_suggester import suggest_schema
from services.session_store import DatasetSession, SessionStore

logging.basicConfig(
    level=getattr(logging, settings.log_level.upper(), logging.INFO),
    format="%(asctime)s %(levelname)s [%(name)s] %(message)s",
)
logger = logging.getLogger("raise.agent.api")

app = FastAPI(
    title="RAISE AI Agent",
    description="AI Agent for dataset analysis and autonomous data quality assessment in RAISE Suite",
    version="0.7.0",
)

# In-memory dataset sessions with automatic expiration (TTL).
SESSIONS = SessionStore(ttl_seconds=settings.session_ttl_minutes * 60)


# --------------------------------------------------
# MODELS & HELPERS
# --------------------------------------------------

class DatasetUploadRequest(BaseModel):
    session_id: str
    filename: str
    columns: list[str]
    rows: list[list[str]]
    schema_definition: dict[str, Any] | None = None
    metadata: dict[str, Any] | None = None


class ChatMessage(BaseModel):
    role: Literal["user", "assistant"]
    content: str


class ChatRequest(BaseModel):
    session_id: str
    question: str
    dataset_profile: dict[str, Any] | None = None
    schema_definition: dict[str, Any] | None = None
    history: list[ChatMessage] = Field(default_factory=list)


class AssessRequest(BaseModel):
    dataset_profile: dict[str, Any] | None = None
    schema_definition: dict[str, Any] | None = None


class SchemaSuggestRequest(BaseModel):
    profile_json: str
    summary_json: str
    dataset_title: str | None = None
    dataset_description: str | None = None


def _metadata_contains_schema(metadata: dict[str, Any] | None) -> bool:
    """Return True when metadata looks like a supported schema/maDMP document."""
    if not isinstance(metadata, dict):
        return False
    return any(
        key in metadata
        for key in ("dmp", "payload_schema", "properties", "fields", "columns")
    )


def _store_dataframe(
    session_id: str,
    filename: str,
    df: pd.DataFrame,
    schema_definition: dict[str, Any] | None = None,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    # Use 1-based row numbers so row_index=1 is always the first data row after the CSV header.
    df = df.copy()
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    effective_schema = schema_definition
    if effective_schema is None and _metadata_contains_schema(metadata):
        effective_schema = metadata

    session = DatasetSession(
        session_id=session_id,
        filename=filename,
        dataframe=df,
        schema_definition=effective_schema,
        metadata=metadata,
    )
    try:
        SESSIONS.add(session)
    except KeyError:
        raise HTTPException(
            status_code=409,
            detail="A dataset already exists for this session.",
        )

    logger.info(
        "stored dataset session=%s file=%s rows=%d cols=%d",
        session_id, filename, len(df), len(df.columns),
    )
    return {
        "message": "Dataset uploaded successfully.",
        "session_id": session_id,
        "filename": filename,
        "row_count": len(df),
        "column_count": len(df.columns),
        "metadata_present": metadata is not None,
        "schema_present": effective_schema is not None,
    }


# --------------------------------------------------
# HEALTH
# --------------------------------------------------

@app.get("/")
def root():
    return {"message": "RAISE AI Agent is running!"}


@app.get("/health")
def health_check():
    SESSIONS.cleanup_expired()
    return {"status": "healthy", "active_sessions": len(SESSIONS)}


# --------------------------------------------------
# DATASET ENDPOINTS
# --------------------------------------------------

@app.post("/datasets")
async def upload_dataset(request: DatasetUploadRequest):
    session_id = request.session_id.strip()
    if not session_id:
        raise HTTPException(status_code=400, detail="Session ID cannot be empty.")
    if not request.filename.strip():
        raise HTTPException(status_code=400, detail="Filename cannot be empty.")
    if not request.columns:
        raise HTTPException(status_code=400, detail="Dataset must contain columns.")
    if len(set(request.columns)) != len(request.columns):
        raise HTTPException(status_code=400, detail="Dataset contains duplicate column names.")

    for index, row in enumerate(request.rows):
        if len(row) != len(request.columns):
            raise HTTPException(
                status_code=400,
                detail=f"Row {index + 1} has {len(row)} values, but expected {len(request.columns)}.",
            )

    df = pd.DataFrame(request.rows, columns=request.columns)
    return _store_dataframe(
        session_id=session_id,
        filename=request.filename,
        df=df,
        schema_definition=request.schema_definition,
        metadata=request.metadata,
    )


@app.post("/datasets/upload")
async def upload_dataset_file(
    session_id: str = Form(...),
    file: UploadFile = File(...),
    metadata_json: str | None = Form(None),
    schema_definition_json: str | None = Form(None),
):
    """Receive a raw CSV file via multipart/form-data (avoids JSON row-array overhead)."""
    clean_session_id = session_id.strip()
    if not clean_session_id:
        raise HTTPException(status_code=400, detail="Session ID cannot be empty.")

    filename = (file.filename or "dataset.csv").strip()
    if not filename.lower().endswith(".csv"):
        raise HTTPException(status_code=400, detail="Only CSV files are supported.")

    # Stream directly from UploadFile's temporary file handle instead of copying
    # the entire file into a separate `bytes` object in RAM.
    stream = file.file
    stream.seek(0, io.SEEK_END)
    file_size = stream.tell()
    if file_size == 0:
        raise HTTPException(status_code=400, detail="Uploaded CSV file is empty.")

    # Reject oversized CSV uploads before parsing them into a DataFrame in memory
    max_upload_bytes = settings.max_upload_mb * 1024 * 1024
    if file_size > max_upload_bytes:
        raise HTTPException(
            status_code=413,
            detail=f"Uploaded CSV file exceeds the {settings.max_upload_mb} MB limit.",
        )

    # Parse ONLY the header line using Python's csv.reader so quoted headers with commas
    # (e.g. '"Last, First",Age') are handled accurately before pandas renames duplicates.
    stream.seek(0)
    first_line_bytes = stream.readline()
    first_line = first_line_bytes.decode("utf-8-sig", errors="replace")
    parsed_headers = next(csv.reader([first_line]), [])
    if not parsed_headers:
        raise HTTPException(status_code=400, detail="Dataset must contain columns.")
    normalized_headers = [h.strip() for h in parsed_headers]
    if len(set(normalized_headers)) != len(normalized_headers):
        raise HTTPException(status_code=400, detail="Dataset contains duplicate column names.")

    stream.seek(0)
    try:
        # Read all cells as strings without auto-converting empty cells to NaN
        # so all 20 analysis tools inspect the exact raw values.
        df = pd.read_csv(
            stream,
            dtype=str,
            keep_default_na=False,
        )
    except Exception as error:
        raise HTTPException(status_code=400, detail=f"Could not parse CSV file: {error}") from error

    if df.columns.empty:
        raise HTTPException(status_code=400, detail="Dataset must contain columns.")

    metadata = _parse_optional_json_form(metadata_json, "metadata_json")
    schema_definition = _parse_optional_json_form(schema_definition_json, "schema_definition_json")

    return _store_dataframe(
        session_id=clean_session_id,
        filename=filename,
        df=df,
        schema_definition=schema_definition,
        metadata=metadata,
    )


def _parse_optional_json_form(raw: str | None, field_name: str) -> dict[str, Any] | None:
    if raw is None or not raw.strip():
        return None
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise HTTPException(status_code=400, detail=f"Invalid JSON in {field_name}: {error}") from error
    if not isinstance(parsed, dict):
        raise HTTPException(status_code=400, detail=f"{field_name} must be a JSON object.")
    return parsed


@app.get("/datasets/{session_id}")
async def get_dataset(session_id: str):
    session = SESSIONS.get(session_id)
    if session is None:
        raise HTTPException(status_code=404, detail="Dataset not found for this session.")

    df = session.dataframe
    return {
        "session_id": session.session_id,
        "filename": session.filename,
        "row_count": len(df),
        "column_count": len(df.columns),
        "columns": df.columns.tolist(),
        "preview": df.head(5).to_dict(orient="records"),
        "metadata_present": session.metadata is not None,
        "schema_present": session.schema_definition is not None,
        "assessment_present": session.last_assessment is not None,
    }


@app.delete("/datasets/{session_id}")
async def delete_dataset(session_id: str):
    deleted = SESSIONS.delete(session_id)
    if deleted:
        logger.info("deleted dataset session=%s", session_id.strip())
        return {
            "message": "Dataset deleted successfully.",
            "session_id": session_id.strip(),
            "deleted": True,
        }
    return {
        "message": "No dataset found for this session; nothing to delete.",
        "session_id": session_id,
        "deleted": False,
    }


# --------------------------------------------------
# AUTONOMOUS ASSESSMENT
# --------------------------------------------------

@app.post("/assess/{session_id}")
async def assess_dataset(session_id: str, request: AssessRequest | None = None):
    session = SESSIONS.get(session_id)
    if session is None:
        raise HTTPException(status_code=404, detail="Dataset not found for this session.")

    req = request or AssessRequest()
    if req.schema_definition is not None and session.schema_definition is None:
        session.schema_definition = req.schema_definition

    try:
        return await asyncio.wait_for(
            run_assessment(
                session,
                dataset_profile=req.dataset_profile,
            ),
            timeout=settings.request_timeout_seconds,
        )
    except asyncio.TimeoutError as error:
        raise HTTPException(
            status_code=504,
            detail=f"Assessment timed out after {settings.request_timeout_seconds}s.",
        ) from error
    # Catch RateLimitError before OpenAIError because RateLimitError subclasses OpenAIError
    except RateLimitError as error:
        raise HTTPException(
            status_code=429,
            detail="LLM rate limit reached. Please wait a few seconds and try again.",
        ) from error
    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}",
        ) from error


# --------------------------------------------------
# CHAT
# --------------------------------------------------

@app.post("/chat")
async def chat(request: ChatRequest):
    if not request.question.strip():
        raise HTTPException(status_code=400, detail="Question cannot be empty.")

    session = SESSIONS.get(request.session_id)
    if session is None:
        raise HTTPException(status_code=404, detail="Dataset not found for this session.")

    effective_schema = request.schema_definition or session.schema_definition
    history = [message.model_dump() for message in request.history]

    try:
        result = await asyncio.wait_for(
            ask_llm(
                question=request.question,
                df=session.dataframe,
                cache=session.tool_cache,
                dataset_profile=request.dataset_profile,
                schema_definition=effective_schema,
                metadata=session.metadata,
                last_assessment=session.last_assessment,
                history=history,
            ),
            timeout=settings.request_timeout_seconds,
        )

        return {
            "session_id": session.session_id,
            "answer": result["answer"],
            "tool_trace": result["tool_trace"],
            "elapsed_seconds": result["elapsed_seconds"],
            "metadata_used": session.metadata is not None,
            "schema_used": effective_schema is not None,
        }
    except asyncio.TimeoutError as error:
        raise HTTPException(
            status_code=504,
            detail=f"Chat timed out after {settings.request_timeout_seconds}s.",
        ) from error
    # Catch RateLimitError before OpenAIError because RateLimitError subclasses OpenAIError
    except RateLimitError as error:
        raise HTTPException(
            status_code=429,
            detail="LLM rate limit reached. Please wait a few seconds and try again.",
        ) from error
    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}",
        ) from error


# --------------------------------------------------
# SCHEMA SUGGESTION (SINGLE LLM GATEWAY)
# --------------------------------------------------

@app.post("/schema/suggest")
async def suggest_dataset_schema(request: SchemaSuggestRequest):
    try:
        return await asyncio.wait_for(
            suggest_schema(
                profile_json=request.profile_json,
                summary_json=request.summary_json,
                dataset_title=request.dataset_title,
                dataset_description=request.dataset_description,
            ),
            timeout=settings.request_timeout_seconds,
        )
    except asyncio.TimeoutError as error:
        raise HTTPException(
            status_code=504,
            detail=f"Schema suggestion timed out after {settings.request_timeout_seconds}s.",
        ) from error
    except ValueError as error:
        raise HTTPException(
            status_code=502,
            detail=f"Invalid LLM schema response: {error}",
        ) from error
    # Catch RateLimitError before OpenAIError because RateLimitError subclasses OpenAIError
    except RateLimitError as error:
        raise HTTPException(
            status_code=429,
            detail="LLM rate limit reached. Please wait a few seconds and try again.",
        ) from error
    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}",
        ) from error
