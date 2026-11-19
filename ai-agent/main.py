
from fastapi import FastAPI

app = FastAPI(
    title="RAISE AI Agent",
    description="AI Agent for dataset analysis in RAISE Suite",
    version="0.1.0"
)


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
