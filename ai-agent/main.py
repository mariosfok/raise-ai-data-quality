
from typing import Any, Literal

from fastapi import FastAPI, HTTPException
from openai import OpenAIError
from pydantic import BaseModel, Field

from services.llm_client import ask_llm


app = FastAPI(
    title="RAISE AI Agent",
    description="AI Agent for dataset analysis in RAISE Suite",
    version="0.2.0"
)


class ChatMessage(BaseModel):
    role: Literal["user", "assistant"]
    content: str


class ChatRequest(BaseModel):
    question: str
    dataset_profile: dict[str, Any] | None = None
    history: list[ChatMessage] = Field(default_factory=list)


@app.get("/")
def root():
    return {
        "message": "RAISE AI Agent is running!"
    }


@app.get("/health")
def health_check():
    return {
        "status": "healthy"
    }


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
            history=history
        )

        return {
            "answer": answer
        }

    except OpenAIError as error:
        raise HTTPException(
            status_code=502,
            detail=f"LLM communication error: {error}"
        ) from error
