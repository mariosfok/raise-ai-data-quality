# RAISE AI Data Quality

> Autonomous AI-powered Data Quality Assessment, Interactive Data Analyst Chat, and FAIR/maDMP Schema Governance for the **RAISE Suite** — powered by local LLMs (LM Studio) with deterministic row-level verification.

![CI](https://github.com/mariosfok/raise-ai-data-quality/actions/workflows/ci.yml/badge.svg)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-brightgreen)
![Python](https://img.shields.io/badge/Python-3.12-blue)
![FastAPI](https://img.shields.io/badge/FastAPI-0.115+-teal)
![React](https://img.shields.io/badge/React-19-61dafb)
![Vite](https://img.shields.io/badge/Vite-8-646cff)

---

## Overview

**RAISE AI Data Quality** is a polyglot web application developed for research data quality assurance within the **RAISE Suite**. It combines deterministic Python/pandas analysis tools with a local OpenAI-compatible LLM (via **LM Studio**) so researchers can inspect tabular datasets privately without sending sensitive data to external cloud APIs.

Every AI-generated quality finding passes through a **row-level DataFrame verification gate** (`verify_findings`) to prevent LLM hallucinations and guarantee that reported row indices and cell values exist in the real dataset.

---

## Key Features

- **3-Phase Autonomous Data Quality Assessment**
  1. **Baseline**: Runs deterministic tools (`dataset_overview`, `assess_data_quality`, `detect_duplicates`, `detect_suspicious_relationships`, `detect_pii`, `check_fair_metadata`, `check_temporal_consistency`, and `validate_schema` when a schema/maDMP is attached).
  2. **Agentic Investigation**: The LLM inspects baseline outputs and invokes additional tools (`query_rows`, `detect_numeric_outliers`, `detect_categorical_and_pattern_anomalies`, etc.) to gather row-level evidence.
  3. **Structured Report & Verification Gate**: Produces a structured JSON report across 6 quality dimensions — **Completeness**, **Validity**, **Uniqueness**, **Consistency**, **Plausibility**, and **Privacy (PII/GDPR)** — then verifies every finding against the live DataFrame and synthesizes any high-confidence deterministic findings omitted by the LLM.
- **20 Read-Only Analytical Tools** (`ai-agent/services/tools/`):
  - **Profiling**: `dataset_overview`, `profile_columns`, `get_value_distribution`
  - **Quality, Privacy & FAIR**: `assess_data_quality`, `detect_duplicates`, `validate_schema`, `detect_pii`, `check_fair_metadata`, `check_temporal_consistency`
  - **Statistics**: `compute_statistics`, `analyze_correlations`, `grouped_statistics`
  - **Anomaly Detection**: `detect_numeric_outliers` (IQR, Z-score, MAD), `detect_multivariate_anomalies` (Isolation Forest), `detect_categorical_and_pattern_anomalies`
  - **Non-Destructive Cleaning**: `suggest_cleaning_actions`, `preview_cleaning_transformation`
  - **Support**: `compare_columns`, `detect_suspicious_relationships`, `query_rows`
- **Interactive AI Data Analyst Chat**: Ask natural-language questions about an uploaded dataset, inspect the live tool-execution trace, and jump directly from any quality finding into chat.
- **maDMP & Schema Governance**: Validate datasets against JSON Schema, Frictionless Table Schema, or RDA/RAISE **maDMP** (`payload_schema`), and generate schema suggestions via the single LLM gateway (`/schema/suggest`).
- **Interactive UI with Row Highlighting & Export**: Preview uploaded CSVs with highlighted anomalous rows/cells, filter findings by dimension, toggle dark/light theme, and export reports to **Markdown** or **JSON**.
- **Resilient Session Lifecycle**: Streaming CSV storage on disk (no full CSVs in Java RAM), optional **PostgreSQL** session & chat persistence, and automatic Python session re-sync if the AI engine restarts.
- **Benchmarks & QLoRA Fine-Tuning**: Includes a ground-truth evaluation benchmark suite (`benchmarks/`) and a QLoRA fine-tuning pipeline (`finetuning/`) for small local models (`qwen3-4b`).

---

## Architecture

```text
React Frontend (Vite, port 5173)
      │  HTTP / REST (proxied to /api/*)
      ▼
Spring Boot Backend (Java 21, port 8080)
  • API Gateway, disk CSV storage, PostgreSQL/InMemory sessions
  • Automatic Python session re-sync & structured ApiErrorResponse
      │  HTTP / REST (multipart/form-data & JSON)
      ▼
Python FastAPI AI Agent (Python 3.12, port 8001)
  • Single LLM Gateway & Single Data Quality Owner
  • In-memory pandas DataFrame (1-based row index) + per-session tool_cache
  • 20 read-only analytical tools & row-level verification gate
      │  OpenAI-compatible API
      ▼
Local LLM Server (LM Studio, port 1234)
```

For full service boundaries, timeout hierarchy, and error contracts, see [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md).

---

## Repository Structure

```text
raise-ai-data-quality/
├── raise-data-quality-frontend/      # React 19 + Vite UI (Quality Inspector, AI Chat, maDMP Editor)
├── raise-data-quality/
│   └── raise-data-quality/           # Spring Boot 4.1.1 (Java 21) API Gateway & Session Owner
├── ai-agent/                         # Python 3.12 FastAPI AI Agent, 20 tools, verification gate
├── benchmarks/                       # Ground-truth datasets, evaluation runner, and benchmark report
├── finetuning/                       # QLoRA dataset generator & Colab training notebook (Qwen3-4B)
└── docs/
    └── ARCHITECTURE_BOUNDARIES.md    # Service boundaries, API contracts, and session lifecycle
```

---

## Prerequisites

- **Java 21** (JDK 21)
- **Python 3.12+**
- **Node.js 20+** and `npm`
- **LM Studio** (or any OpenAI-compatible local LLM server running on `http://localhost:1234/v1`)
- *(Optional)* **PostgreSQL** for persistent session & chat history (falls back to in-memory storage automatically when not configured)

---

## Quick Start

### 1. Start the Local LLM Server (LM Studio)
Load a tool-calling capable model (default configured in `ai-agent/config.py`: `qwen/qwen3-4b-2507`) and start the local server on `http://localhost:1234/v1`.

You can override model/timeout settings by creating `ai-agent/.env`:
```env
LM_STUDIO_BASE_URL=http://localhost:1234/v1
LM_STUDIO_MODEL=qwen/qwen3-4b-2507
LLM_TIMEOUT_SECONDS=120
REQUEST_TIMEOUT_SECONDS=300
```

### 2. Start the Python FastAPI AI Agent (Port `8001`)
```powershell
cd ai-agent
python -m venv .venv
.\.venv\Scripts\pip.exe install -r requirements.txt
.\.venv\Scripts\uvicorn.exe main:app --port 8001 --reload
```

### 3. Start the Spring Boot Backend (Port `8080`)
*(Optional)* To enable PostgreSQL session persistence, create a gitignored `raise-data-quality/raise-data-quality/src/main/resources/application-local.properties` file:
```properties
session.db.url=jdbc:postgresql://localhost:5432/raise_dq
session.db.username=postgres
session.db.password=your_password
```

Run Spring Boot:
```powershell
cd raise-data-quality\raise-data-quality
.\mvnw.cmd spring-boot:run
```

### 4. Start the React Frontend (Port `5173`)
```powershell
cd raise-data-quality-frontend
npm install
npm run dev
```

Open **http://localhost:5173** in your browser.

---

## Main API Endpoints (Spring Boot)

| Method & Path | Description |
| :--- | :--- |
| `POST /api/ai/agent/upload` | Upload CSV (+ optional `metadata` and `madmp` JSON files) and start a session |
| `POST /api/ai/agent/assess/{sessionId}` | Run the 3-phase autonomous data quality assessment |
| `POST /api/ai/agent/chat` | Ask a natural-language question with server-side chat history |
| `GET /api/ai/agent/datasets/{sessionId}/preview` | Stream first `N` rows from disk for UI table preview & highlighting |
| `GET /api/ai/agent/sessions` | List active analysis sessions |
| `DELETE /api/ai/agent/datasets/{sessionId}` | Delete session from Spring Boot, disk, and Python memory |
| `POST /api/schema/suggest` | LLM-assisted maDMP `payload_schema` suggestion |
| `POST /api/schema/validate` | Deterministic schema/maDMP validation |
| `GET /api/health` | Service health check |

---

## Running Tests & Benchmarks

### Python AI Agent Tests
```powershell
cd ai-agent
.\.venv\Scripts\python.exe -m pytest tests/test_api_and_assessment.py tests/test_tools_and_sessions.py -v
```

### Spring Boot Tests
```powershell
cd raise-data-quality\raise-data-quality
.\mvnw.cmd test
```

### Ground-Truth Benchmark Suite
With the Python agent and LM Studio running:
```powershell
cd benchmarks
..\ai-agent\.venv\Scripts\python.exe run_benchmark.py
```

---

## License

Developed as a University of Macedonia (UoM) Computer Science thesis project for the **RAISE Suite**.
