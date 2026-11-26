"""FastAPI entrypoint for the RAISE AI Data Quality Agent."""

from __future__ import annotations

import asyncio
import io
import json
import logging
from typing import Any, Literal

import pandas as pd
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.responses import StreamingResponse
from openai import OpenAIError
from pydantic import BaseModel, Field

from config import settings
from services.assessment import run_assessment
from services.llm_client import ask_llm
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
    data_quality_findings: dict[str, Any] | None = None
    schema_definition: dict[str, Any] | None = None
    history: list[ChatMessage] = Field(default_factory=list)


class AssessRequest(BaseModel):
    dataset_profile: dict[str, Any] | None = None
    data_quality_findings: dict[str, Any] | None = None
    schema_definition: dict[str, Any] | None = None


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


def _parse_optional_json(raw: str | None, field_name: str) -> dict[str, Any] | None:
    if raw is None or not raw.strip():
        return None
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise HTTPException(status_code=400, detail=f"Invalid JSON in '{field_name}': {error}")
    if not isinstance(parsed, dict):
        raise HTTPException(status_code=400, detail=f"'{field_name}' must be a JSON object.")
    return parsed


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
async def upload_dataset_csv(
    session_id: str = Form(...),
    file: UploadFile = File(...),
    metadata: str | None = Form(None),
    schema_definition: str | None = Form(None),
):
    """Upload a raw CSV file directly (more efficient for larger datasets)."""
    sid = session_id.strip()
    if not sid:
        raise HTTPException(status_code=400, detail="Session ID cannot be empty.")

    filename = (file.filename or "dataset.csv").strip()
    raw_bytes = await file.read()
    if not raw_bytes:
        raise HTTPException(status_code=400, detail="Uploaded CSV file is empty.")

    try:
        df = pd.read_csv(io.BytesIO(raw_bytes), dtype=str, keep_default_na=False)
    except Exception as error:
        raise HTTPException(status_code=400, detail=f"Could not parse CSV: {error}")

    if df.columns.empty:
        raise HTTPException(status_code=400, detail="Dataset must contain columns.")

    # Strip UTF-8 BOM and whitespace from column names.
    df.columns = [str(c).lstrip("\ufeff").strip() for c in df.columns]
    if len(set(df.columns)) != len(df.columns):
        raise HTTPException(status_code=400, detail="Dataset contains duplicate column names.")

    parsed_metadata = _parse_optional_json(metadata, "metadata")
    parsed_schema = _parse_optional_json(schema_definition, "schema_definition")

    return _store_dataframe(
        session_id=sid,
        filename=filename,
        df=df,
        schema_definition=parsed_schema,
        metadata=parsed_metadata,
    )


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
                data_quality_findings=req.data_quality_findings,
            ),
            timeout=settings.request_timeout_seconds,
        )
    except asyncio.TimeoutError as error:
        raise HTTPException(
            status_code=504,
            detail=f"Assessment timed out after {settings.request_timeout_seconds}s.",
        ) from error
    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}",
        ) from error


def _format_sse(event: str, data: dict[str, Any]) -> str:
    """Format one Server-Sent Event frame."""
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False, default=str)}\n\n"


@app.post("/assess/{session_id}/stream")
async def assess_dataset_stream(session_id: str, request: AssessRequest | None = None):
    """Stream autonomous assessment progress (phases & tool calls) via SSE."""
    session = SESSIONS.get(session_id)
    if session is None:
        raise HTTPException(status_code=404, detail="Dataset not found for this session.")

    req = request or AssessRequest()
    if req.schema_definition is not None and session.schema_definition is None:
        session.schema_definition = req.schema_definition

    queue: asyncio.Queue[tuple[str, dict[str, Any]] | None] = asyncio.Queue()

    async def on_event(event_name: str, payload: dict[str, Any]) -> None:
        await queue.put((event_name, payload))

    async def producer() -> None:
        try:
            result = await asyncio.wait_for(
                run_assessment(
                    session,
                    dataset_profile=req.dataset_profile,
                    data_quality_findings=req.data_quality_findings,
                    on_event=on_event,
                ),
                timeout=settings.request_timeout_seconds,
            )
            await queue.put(("complete", result))
        except asyncio.TimeoutError:
            await queue.put(("error", {"error": f"Assessment timed out after {settings.request_timeout_seconds}s."}))
        except OpenAIError as error:
            await queue.put(("error", {"error": f"LLM communication error: {error}"}))
        except Exception as error:
            logger.exception("Streaming assessment failed")
            await queue.put(("error", {"error": f"Assessment failed: {error}"}))
        finally:
            await queue.put(None)  # Sentinel signaling end of stream

    async def event_generator():
        yield ": connected\n\n"
        task = asyncio.create_task(producer())
        try:
            while True:
                item = await queue.get()
                if item is None:
                    break
                event_name, payload = item
                yield _format_sse(event_name, payload)
        finally:
            if not task.done():
                task.cancel()

    return StreamingResponse(
        event_generator(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )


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
                data_quality_findings=request.data_quality_findings,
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
    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}",
        ) from error
