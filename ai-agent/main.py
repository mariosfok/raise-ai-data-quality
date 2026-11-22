
from typing import Any, Literal

import pandas as pd

from fastapi import FastAPI, HTTPException
from openai import OpenAIError
from pydantic import BaseModel, Field

from services.llm_client import ask_llm


app = FastAPI(
    title="RAISE AI Agent",
    description="AI Agent for dataset analysis in RAISE Suite",
    version="0.3.0"
)


# --------------------------------------------------
# DATASET STORAGE
# --------------------------------------------------

# Temporary in-memory storage.
# Each session_id is associated with a Pandas DataFrame.
DATASETS: dict[str, dict[str, Any]] = {}


class DatasetUploadRequest(BaseModel):
    session_id: str
    filename: str
    columns: list[str]
    rows: list[list[str]]


@app.post("/datasets")
async def upload_dataset(request: DatasetUploadRequest):

    session_id = request.session_id.strip()

    if not session_id:
        raise HTTPException(
            status_code=400,
            detail="Session ID cannot be empty."
        )

    if not request.filename.strip():
        raise HTTPException(
            status_code=400,
            detail="Filename cannot be empty."
        )

    if not request.columns:
        raise HTTPException(
            status_code=400,
            detail="Dataset must contain columns."
        )

    # Every row must have the same number of values as the header.
    for index, row in enumerate(request.rows):
        if len(row) != len(request.columns):
            raise HTTPException(
                status_code=400,
                detail=(
                    f"Row {index + 1} has {len(row)} values, "
                    f"but expected {len(request.columns)}."
                )
            )

    if session_id in DATASETS:
        raise HTTPException(
            status_code=409,
            detail="A dataset already exists for this session."
        )

    # Convert the received data into a Pandas DataFrame.
    df = pd.DataFrame(
        request.rows,
        columns=request.columns
    )

    # Store the DataFrame for later analysis.
    DATASETS[session_id] = {
        "filename": request.filename,
        "dataframe": df
    }

    return {
        "message": "Dataset uploaded successfully.",
        "session_id": session_id,
        "filename": request.filename,
        "row_count": len(df),
        "column_count": len(df.columns)
    }


@app.get("/datasets/{session_id}")
async def get_dataset(session_id: str):

    dataset = DATASETS.get(session_id)

    if dataset is None:
        raise HTTPException(
            status_code=404,
            detail="Dataset not found for this session."
        )

    df = dataset["dataframe"]

    return {
        "session_id": session_id,
        "filename": dataset["filename"],
        "row_count": len(df),
        "column_count": len(df.columns),
        "columns": df.columns.tolist(),
        "preview": df.head(5).to_dict(orient="records")
    }


@app.delete("/datasets/{session_id}")
async def delete_dataset(session_id: str):

    if session_id not in DATASETS:
        raise HTTPException(
            status_code=404,
            detail="Dataset not found for this session."
        )

    del DATASETS[session_id]

    return {
        "message": "Dataset deleted successfully.",
        "session_id": session_id
    }


# --------------------------------------------------
# CHAT
# --------------------------------------------------

class ChatMessage(BaseModel):
    role: Literal["user", "assistant"]
    content: str


class ChatRequest(BaseModel):
    question: str
    dataset_profile: dict[str, Any] | None = None
    data_quality_findings: dict[str, Any] | None = None
    history: list[ChatMessage] = Field(default_factory=list)


@app.get("/")
def root():
    return {"message": "RAISE AI Agent is running!"}


@app.get("/health")
def health_check():
    return {"status": "healthy"}


@app.post("/chat")
async def chat(request: ChatRequest):

    if not request.question.strip():
        raise HTTPException(
            status_code=400,
            detail="Question cannot be empty."
        )

    history = [
        message.model_dump()
        for message in request.history
    ]

    try:
        answer = await ask_llm(
            question=request.question,
            dataset_profile=request.dataset_profile,
            data_quality_findings=request.data_quality_findings,
            history=history
        )

        return {"answer": answer}

    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}"
        ) from error
