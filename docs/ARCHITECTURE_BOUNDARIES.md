# Service Boundaries, API Contracts & Session Lifecycle

This document defines the architectural boundaries between the **Spring Boot backend** (`raise-data-quality`) and the **Python FastAPI AI Agent** (`ai-agent`) in the RAISE AI Data Quality system.

---

## 1. High-Level System Overview

```text
React Frontend
      │  (HTTP / REST)
      ▼
Spring Boot Backend (Application Owner & API Gateway)
      │  (HTTP / REST — JSON contracts, 10s connect / 310s read timeout)
      ▼
Python FastAPI AI Agent (DataFrame & AI Execution Engine)
      │  (OpenAI-compatible API — 120s per-call / 300s workflow timeout)
      ▼
Local LLM Server (LM Studio — Inference Only)
```

---

## 2. Service Boundaries (What Each Service Is Allowed To Do)

### Spring Boot Backend (`raise-data-quality`)

| Allowed (Responsibilities) | Not Allowed (Out of Scope) |
| :--- | :--- |
| Act as the single API gateway for the React frontend | Execute pandas / statistical / ML computations (e.g., Isolation Forest) |
| Receive file uploads (CSV, metadata JSON, maDMP/schema JSON) and validate file format/headers | Run duplicate deterministic data quality checks for the AI Agent flow (owned by Python) |
| Run lightweight CSV profiling (`CsvProfilerService`) for session context & preview | Run agentic tool-calling loops |
| Own the **application session lifecycle** (`AnalystSessionService`) and conversation history | Expose raw Python / LM Studio stack traces directly to the frontend |
| Handle database connections, evaluation benchmarks, and future DB persistence | |
| Enforce HTTP timeouts, status-code mapping, and structured error responses | |

> **Single LLM Gateway:** All active user flows (`/api/ai/agent/*`, `/api/database/quality-check`, `/api/schema/suggest`) route LLM inference exclusively through the Python FastAPI AI Agent (`/assess`, `/chat`, `/schema/suggest`). `AiService` / `AiAnalysisService` remain isolated solely for the legacy comparison benchmark (`/api/evaluation/run`).

### Python FastAPI AI Agent (`ai-agent`)

| Allowed (Responsibilities) | Not Allowed (Out of Scope) |
| :--- | :--- |
| Store the uploaded dataset as an in-memory `pandas.DataFrame` (1-based row index) | Serve the React frontend directly |
| Execute the 20 read-only analytical tools (`services/tools/`) | Mutate the stored `DataFrame` (cleaning tools are preview-only) |
| Run the LLM tool-calling loop (`/chat`) and 3-phase assessment (`/assess`) | Manage user authentication, frontend sessions, or persistent database history |
| Cache tool results (`tool_cache`) and store the latest assessment (`last_assessment`) per session | Return unverified LLM findings without passing through `verify_findings()` |
| Enforce per-call (`120s`) and per-workflow (`300s`) timeouts and context-window limits | |

---

## 3. State Management & Session Ownership

| Responsibility | Owner | Implementation |
| :--- | :--- | :--- |
| Application analysis lifecycle | **Spring Boot** | `AnalystSessionService` (`AnalystSession`) |
| Persistent sessions, metadata & chat history | **PostgreSQL via Spring Boot** | `PostgresSessionRepository` (`analysis_sessions`, `chat_messages`), `InMemorySessionRepository` fallback |
| Raw uploaded CSV files | **Local Disk via Spring Boot** | `DatasetStorageService` (`storage/sessions/{sessionId}/dataset.csv`) |
| Frontend connection / HTTP | **Spring Boot** | `AiAgentController`, `DatabaseController`, `SchemaController` |
| AI processing session | **Python** | `SessionStore` (`DatasetSession`) |
| In-memory `DataFrame` | **Python** | `DatasetSession.dataframe` |
| AI execution state (`tool_cache`, `last_assessment`) | **Python** | `DatasetSession` |

### Session Lifecycle States

```text
CREATED ──► READY ──► ANALYZING ──► COMPLETED
  │           │           │              │
  │           ▼           ▼              ▼
  └──────► FAILED      FAILED         EXPIRED / DELETED
```

1. **Upload (`CREATED` → `READY`)**: Spring Boot validates file format/headers, streams the raw CSV directly to disk (`DatasetStorageService`, without loading `byte[]` into RAM), runs lightweight streaming profiling (`CsvProfilerService`), persists `AnalystSession` (`TTL = 30 min`), and streams the raw CSV file to Python via `POST /datasets/upload` (`multipart/form-data`, `TTL = 60 min`). If Python upload fails, Spring Boot rolls back both the persisted session and disk file.
2. **Assessment (`READY` → `ANALYZING` → `COMPLETED` | `FAILED`)**: Spring Boot sends session context to Python (`POST /assess/{sessionId}`). Python runs Baseline → Investigation → Report + Verification and caches `last_assessment`. Spring Boot persists the final status and `last_assessment`.
3. **Chat (`READY` / `COMPLETED`)**: Spring Boot sends the question + server-side `history` to Python (`POST /chat`). History is persisted in Spring Boot (`chat_messages`) **only after** Python succeeds.
4. **Cleanup (`EXPIRED` / `DELETED`)**: When a session expires in Spring Boot (30 min) or is deleted by the user, Spring Boot removes the database record, deletes the disk CSV, and calls `DELETE /datasets/{sessionId}` on Python. Python also runs its own TTL cleanup (60 min) as a safety net against memory leaks.

### Desync Policy: What If the Python Session Expires or Python Restarts?

Because Python stores sessions in memory, a Python restart (or TTL expiration) can leave Spring Boot with an active `AnalystSession` while Python returns **`404 Not Found`**.

**Implemented Handling Strategy:**
1. **Primary (Automatic Re-sync):** When `PythonAgentClient` receives `404` (`PYTHON_SESSION_NOT_FOUND`) for a session that still exists in Spring Boot, Spring Boot streams the stored CSV file from disk (`storage/sessions/{sessionId}/dataset.csv`) along with `metadata` and `schemaDefinition` via `POST /datasets/upload` and retries the `/assess` or `/chat` request **once**.
2. **Fallback (Clean Expiration):** If the disk file is missing or the retry still receives `404`, Spring Boot removes the stale session and returns **`410 Gone`** with error code `SESSION_EXPIRED`, instructing the frontend to prompt the user to re-upload.

---

## 4. Service-to-Service API & Error Contracts

### Endpoints (Spring Boot → Python)

| Method & Path | Purpose | Timeout Budget |
| :--- | :--- | :--- |
| `POST /datasets/upload` | Active raw CSV `multipart/form-data` upload (+ optional `metadata_json`, `schema_definition_json`) | Fast (< 5s) |
| `POST /datasets` | Legacy JSON row-array dataset upload (retained for backward compatibility / unit tests) | Fast (< 5s) |
| `POST /assess/{session_id}` | Run 3-phase autonomous data quality assessment | Python `300s` / Java `310s` |
| `POST /chat` | Run interactive tool-calling chat turn | Python `300s` / Java `310s` |
| `POST /schema/suggest` | LLM-assisted maDMP `payload_schema` suggestion (single LLM gateway) | Python `300s` / Java `310s` |
| `DELETE /datasets/{session_id}` | Release dataset from Python memory | Fast (< 5s) |
| `GET /health` | Liveness and active session count | Fast (< 5s) |

### Timeout Hierarchy

```text
Single LLM call (Python AsyncOpenAI):  120s
Full AI workflow (Python asyncio):     300s
Spring Boot RestClient read timeout:   310s  (must stay > Python workflow timeout)
Spring Boot RestClient connect timeout: 10s
```

### Standard Error Response Contract (`ApiErrorResponse`)

Every error returned by Spring Boot to the frontend follows a consistent JSON shape (keeping `"error"` for frontend compatibility):

```json
{
  "code": "AI_AGENT_TIMEOUT",
  "error": "Python AI Agent timed out during assessment.",
  "source": "python-agent",
  "retryable": true
}
```

| Python / Network Failure | Java Exception / Status | Error Code | Retryable |
| :--- | :--- | :--- | :--- |
| Validation error (`400`) | `400 Bad Request` | `INVALID_REQUEST` | `false` |
| Session missing in Python (`404`) | Re-sync once, else `410 Gone` | `SESSION_EXPIRED` | `false` |
| Session already exists (`409`) | `409 Conflict` | `SESSION_CONFLICT` | `false` |
| LLM communication error (`502`) | `502 Bad Gateway` | `LLM_UNAVAILABLE` | `true` |
| Python unreachable / connection refused | `503 Service Unavailable` | `AI_AGENT_UNAVAILABLE` | `true` |
| Python timeout (`504`) or Java read timeout | `504 Gateway Timeout` | `AI_AGENT_TIMEOUT` | `true` |
| Invalid / empty JSON payload | `502 Bad Gateway` | `INVALID_AGENT_RESPONSE` | `true` |

---

## 5. Deterministic vs. AI Findings Contract

In the **AI Agent flow** (`/api/ai/agent/*`), **Python is the single owner** of all data quality checks (avoiding duplicate deterministic checks in Java and Python). Within Python, responsibilities are split clearly between deterministic tools (`origin: "deterministic_tool"`) and AI semantic reasoning (`origin: "ai_semantic"`):

| Dimension | Primary Owner (inside Python Agent) | Verification / Rule |
| :--- | :--- | :--- |
| **Completeness** (missing / empty values) | Deterministic tool (`assess_data_quality`) | Exact 1-based row numbers; never invented by LLM |
| **Validity** (types, schema, bounds, enums, regex) | Deterministic tools (`assess_data_quality`, `validate_schema`) | Authoritative against maDMP / JSON Schema |
| **Uniqueness** (exact & key duplicates) | Deterministic tool (`detect_duplicates`) | Exact duplicate row groups |
| **Consistency** (casing, spelling variants, formats, cross-column contradictions) | Hybrid (deterministic tools + LLM semantic synthesis) | Must pass `verify_findings()` against the real `DataFrame` |
| **Plausibility** (semantic outliers, domain-implausible values) | Hybrid (statistical outlier tools + LLM domain reasoning) | Reported as *potential anomalies*, verified against real cell values |
| **Privacy (PII / GDPR)** | Deterministic pattern tool (`detect_pii`) + LLM reporting | Verified against real matching rows |

**Anti-Duplication & Verification Rules:**
* Every accepted finding carries `"origin": "deterministic_tool" | "ai_semantic"` and `"verification": "verified" | "rows_only" | "unverified"`.
* `verify_findings()` deduplicates reworded findings covering overlapping rows for the same `(dimension, column)` and records duplicates in `rejected_findings`.
* Java's `DataQualityChecker` remains isolated to the legacy `/analyze` (`AiAnalysisService`) flow and is no longer invoked during AI Agent uploads.
