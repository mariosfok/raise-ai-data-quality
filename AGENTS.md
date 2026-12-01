# AGENTS.md

## Project snapshot

This repository implements the **RAISE AI Data Quality** system using a polyglot architecture:

- **React Frontend**: `raise-data-quality-frontend/` (Vite + React, talks ONLY to Spring Boot)
- **Spring Boot Backend** (Application & Storage Owner): `raise-data-quality/raise-data-quality/` (Java 21, Spring Boot 4.1.1, base package `raise_data_quality`)
- **Python FastAPI AI Agent** (Data & AI Engine / Single LLM Gateway): `ai-agent/` (Python 3.12, FastAPI, pandas, scikit-learn, OpenAI-compatible client)
- **Architecture & Contracts Reference**: `docs/ARCHITECTURE_BOUNDARIES.md`

---

## Repository layout

### Spring Boot (`raise-data-quality/raise-data-quality/src/main/java/raise_data_quality/`)
- `config/` — `RestClientConfig` (`10s` connect / `310s` read timeout), `SessionPersistenceConfig` (PostgreSQL vs InMemory selector)
- `controller/` — `AiAgentController` (`/api/ai/agent/*`), `DatabaseController` (`/api/database/*`), `SchemaController` (`/api/schema/*`), `EvaluationController` (`/api/evaluation/*`), `HealthController` (`/api/health`)
- `dto/` — `ApiErrorResponse`, `SchemaSuggestion`
- `service/AiAgentService.java` — orchestrates disk upload, session lifecycle, automatic Python re-sync, `/assess`, `/chat`, and streaming previews
- `service/analyst/` — `AnalystSessionService`, `DatasetStorageService` (raw CSV on disk), `PythonAgentClient` (typed DTOs + HTTP error translation), `PythonAgentException`, `SessionExpiredException`, `model/` (`AnalystSession`, `ChatMessage`, `SessionStatus`), `persistence/` (`SessionRepository`, `PostgresSessionRepository`, `InMemorySessionRepository`)
- `service/csv/` — `CsvBatchReader` (streaming CSV reader)
- `service/database/` — JDBC inspection and table extraction for PostgreSQL / MySQL
- `service/schema/` — `SchemaGenerationService` (calls Python `/schema/suggest`) and `SchemaValidationService`
- `evaluation/` — Ground Truth evaluation harness (`EvaluationService`, `EvaluationMetrics`, `EvaluationFindingMapper`)
- `legacy/` — isolated legacy direct-LLM pipeline (`AiService`, `AiAnalysisService`, `DataQualityChecker`, `StatisticalAnomalyDetector`, `Finding`) retained solely for `/api/evaluation/run` comparison benchmarks; **do not add new features here**

### Python AI Agent (`ai-agent/`)
- `main.py` — FastAPI entrypoint (`/datasets/upload`, `/datasets`, `/assess/{session_id}`, `/chat`, `/schema/suggest`, `/health`)
- `config.py` — tunable settings (`lm_studio_model`, `llm_timeout_seconds=120`, `request_timeout_seconds=300`, `session_ttl_minutes=60`)
- `services/assessment.py` — 3-phase assessment (Baseline → Agentic Investigation → Structured Report + `verify_findings` with `origin` tagging and row-overlap deduplication)
- `services/llm_client.py` — LM Studio client (`AsyncOpenAI`), context engineering, tool caching, and `run_tool_loop`
- `services/schema_suggester.py` — LLM-assisted maDMP `payload_schema` suggestion
- `services/session_store.py` — in-memory `SessionStore` with TTL
- `services/tools/` — 20 read-only pandas/scikit-learn analysis tools

---

## Build and test commands

### Spring Boot (Windows PowerShell)
```powershell
cd raise-data-quality\raise-data-quality
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

### Python AI Agent (Windows PowerShell)
```powershell
cd ai-agent
.\.venv\Scripts\python.exe -m pytest tests/test_api_and_assessment.py tests/test_tools_and_sessions.py -v
.\.venv\Scripts\uvicorn.exe main:app --port 8001 --reload
```

---

## Coding conventions & architectural rules

1. **Single LLM Gateway**: All active LLM calls (`/assess`, `/chat`, `/schema/suggest`) MUST go through the Python FastAPI service. Never add direct LM Studio calls in Java.
2. **Single Data Quality Owner**: In the AI Agent flow, Python owns all data quality checks (both deterministic tools and AI semantic checks). Do not re-introduce duplicate deterministic checks in Java `AiAgentService`.
3. **Streaming & Storage**:
   - Store uploaded CSVs on local disk via `DatasetStorageService` using `InputStream` (never `file.getBytes()` or full `CsvTable` in Java RAM).
   - Stream CSV files to Python via `POST /datasets/upload` (`multipart/form-data`), not JSON row arrays.
   - Store session metadata, status, last assessment, and chat history via `SessionRepository` (PostgreSQL via `PostgresSessionRepository` when `session.db.url` is set in gitignored `application-local.properties`).
4. **Typed Contracts & Error Handling**:
   - Use typed records in `PythonAgentClient` (`AgentAssessResponse`, `AgentChatResponse`, `AgentDatasetResponse`, `AgentFinding`, `AgentToolTraceItem`).
   - Return `ApiErrorResponse(code, error, source, retryable)` from Spring Boot controllers; map `SessionExpiredException` to `410 Gone` and `PythonAgentException` to its exact HTTP status (`400`, `404`, `409`, `502`, `503`, `504`).
5. **Secrets**: Never commit real DB passwords or secrets into `application.properties`. Put local credentials in `application-local.properties` (gitignored) or environment variables.
6. **Generated directories**: Ignore `target/`, `node_modules/`, `storage/`, and `.venv/` during edits and code review.
