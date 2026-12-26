# RAISE AI Data Quality

> Autonomous AI-powered **Data Quality Assessment**, **Interactive Data Analyst Chat**, and **FAIR / maDMP Schema Governance** for the **RAISE Suite** — combining deterministic Python analytics with local OpenAI-compatible LLMs and row-level verification.

[![Live Demo](https://img.shields.io/badge/Live%20Demo-Vercel-000000?logo=vercel)](https://raise-ai-data-quality.vercel.app/)
[![CI](https://github.com/mariosfok/raise-ai-data-quality/actions/workflows/ci.yml/badge.svg)](https://github.com/mariosfok/raise-ai-data-quality/actions/workflows/ci.yml)
![Python](https://img.shields.io/badge/Python-3.12-blue)
![FastAPI](https://img.shields.io/badge/FastAPI-0.115+-009688)
![React](https://img.shields.io/badge/React-19-61dafb)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-6db33f)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ed)

> **Live Demo:** [https://raise-ai-data-quality.vercel.app/](https://raise-ai-data-quality.vercel.app/)  
> *Hosted on Vercel + Render (Free Tier) + Groq. The first request may take ~30–60s to wake the backend up. Please use sample or non-sensitive datasets in the public demo — or self-host locally with Docker + LM Studio for 100% offline GDPR privacy.*

---

## Overview

**RAISE AI Data Quality** is a full-stack, containerized data quality evaluation platform built for research datasets within the **RAISE Suite** ecosystem. It pairs deterministic `pandas` / `scikit-learn` tools with a local OpenAI-compatible LLM (via **LM Studio**) so sensitive tabular datasets can be audited without leaving the local environment.

To prevent LLM hallucinations, every AI-generated finding passes through a **row-level DataFrame verification gate** (`verify_findings`) that checks reported row indices and cell values against the live dataset before returning results to the user.

**About RAISE Suite:** [RAISE](https://raise-science.eu/) (*Research Analysis Identifier System*) is an EU-funded Horizon Europe / EOSC open-science ecosystem that shifts research from merely downloading raw files to sending processing algorithms directly to FAIR, processing-ready datasets. This platform serves as a pre-processing Data Quality Gate and maDMP governance assistant aligned with that vision.

### How It Works

1. **Upload or Connect** — Upload a CSV (up to `20 MB` by default) with optional metadata/maDMP JSON, or inspect a table from an external PostgreSQL/MySQL/MariaDB database.
2. **Run 3-Phase Quality Audit** — Combine deterministic checks, agentic tool calling, and row-level DataFrame verification (`verify_findings`) to surface verified issues across 6 dimensions.
3. **Inspect & Chat** — Jump from any finding to highlighted rows in the dataset preview or ask follow-up questions in the AI Data Analyst chat.
4. **Generate & Export maDMP** — Build an editable RDA/RAISE maDMP `payload_schema` (batched for wide CSVs, with deterministic profile fallback if the LLM is unavailable) and download the JSON.

---

## Screenshots

### Autonomous Quality Assessment
*3-phase assessment with dimension filtering, row-level verification badges, GDPR/maDMP conflict detection, and one-click jump to table inspection or AI chat.*

![Autonomous Quality Assessment](docs/images/assessment-dashboard.jpg)

### Interactive AI Data Analyst Chat
*Context-aware Q&A linked directly to findings, with non-destructive cleaning previews and actionable recommendations.*

![Interactive AI Data Analyst Chat](docs/images/ai-chat.jpg)

### maDMP & Payload Schema Governance
*LLM-assisted schema generation with interactive field constraints and live RDA/RAISE maDMP JSON preview & export.*

![maDMP Payload Schema Governance](docs/images/madmp-schema.jpg)

---

## Architecture

```mermaid
flowchart TD
    UI["React 19 + Vite UI<br/>(Port 3000 Docker / 5173 Dev)"] -->|REST /api/*| SB["Spring Boot 4.1.1 (Java 21)<br/>API Gateway • Streaming CSV Storage • Sessions<br/>(Port 8080)"]
    SB -->|JDBC| PG[("PostgreSQL 16<br/>Sessions & Chat History<br/>(Internal 5432 / Host 127.0.0.1:5433)")]
    SB -->|multipart/form-data & JSON| PY["FastAPI AI Agent (Python 3.12)<br/>Single LLM Gateway • 20 Analytical Tools • Verification Gate<br/>(Port 8001)"]
    PY -->|OpenAI-Compatible API| LLM["OpenAI-Compatible LLM<br/>Local LM Studio (raise-qwen3-4b-ft-v2) or Cloud (Groq / Gemini)"]
```

- **React Frontend**: Upload CSVs/schemas, run multi-stage quality audits, inspect row-level highlights, export reports (Markdown/JSON), and chat with the AI analyst.
- **Spring Boot Backend**: Streams uploaded CSVs to disk (no full datasets in Java RAM), manages session lifecycle and PostgreSQL persistence, and automatically re-syncs sessions if the Python service restarts.
- **FastAPI AI Agent**: Owns all data quality tools and LLM interactions (`AsyncOpenAI`), caches tool outputs per session, and enforces row-level verification.

> For service boundaries, timeout hierarchy, and error contracts, see [`docs/ARCHITECTURE_BOUNDARIES.md`](docs/ARCHITECTURE_BOUNDARIES.md).

---

## Key Features

- **3-Phase Autonomous Assessment**:
  1. **Baseline** — runs deterministic profiling, duplicate, PII, FAIR metadata, temporal, and schema checks.
  2. **Agentic Investigation** — the LLM inspects baseline results and calls additional tools to gather row-level evidence.
  3. **Structured Report & Verification Gate** — outputs findings across 6 dimensions (**Completeness**, **Validity**, **Uniqueness**, **Consistency**, **Plausibility**, **Privacy/PII**) and verifies every finding against the live DataFrame.
- **20 Read-Only Analytical Tools**: Modular `pandas` / `scikit-learn` toolkit for profiling, statistics, anomaly detection (IQR, Z-score, MAD, Isolation Forest), PII/GDPR checks, and non-destructive cleaning previews.
- **Interactive AI Data Analyst Chat**: Natural-language Q&A over uploaded datasets with server-side chat history, live tool-execution traces, and one-click jump from any finding to chat.
- **maDMP & Schema Governance**: Validate datasets against JSON Schema, Frictionless Table Schema, or RDA/RAISE **maDMP** (`payload_schema`), and generate schema suggestions via `/schema/suggest`.
- **External Database Inspection & Security Controls**: Connect read-only to PostgreSQL/MySQL/MariaDB tables (`/api/database/*`), with configurable upload limits (`MAX_UPLOAD_MB`), toggleable database endpoints (`DATABASE_ENDPOINTS_ENABLED`), an optional `X-API-Key` guard (`APP_API_KEY`), and loopback-bound Docker ports (`127.0.0.1`).
- **Benchmarks & QLoRA Fine-Tuning**: Ground-truth evaluation suite (`benchmarks/`) and a Python JSONL dataset generator + QLoRA fine-tuning workflow (`finetuning/`) for `Qwen3-4B`.

<details>
<summary><strong>View all 20 analytical tools (<code>ai-agent/services/tools/</code>)</strong></summary>

| Category | Tools |
| :--- | :--- |
| **Profiling** | `dataset_overview`, `profile_columns`, `get_value_distribution` |
| **Quality, Privacy & FAIR** | `assess_data_quality`, `detect_duplicates`, `validate_schema`, `detect_pii`, `check_fair_metadata`, `check_temporal_consistency` |
| **Statistics** | `compute_statistics`, `analyze_correlations`, `grouped_statistics` |
| **Anomaly Detection** | `detect_numeric_outliers` (IQR, Z-score, MAD), `detect_multivariate_anomalies` (Isolation Forest), `detect_categorical_and_pattern_anomalies` |
| **Non-Destructive Cleaning** | `suggest_cleaning_actions`, `preview_cleaning_transformation` |
| **Support** | `compare_columns`, `detect_suspicious_relationships`, `query_rows` |

</details>

---

## Quick Start

### Prerequisites
- **LM Studio** running locally on `http://localhost:1234/v1` with a tool-calling model loaded (default: `raise-qwen3-4b-ft-v2`) — **or** any OpenAI-compatible cloud API (e.g., Groq, Google Gemini) configured in `.env` (no local GPU required).
- **Docker & Docker Compose** *(recommended)* — or Java 21, Python 3.12+, and Node.js 20+ for manual setup.

### Option 1: Docker Compose (Recommended)

Runs the full 4-service stack (**PostgreSQL 16**, **FastAPI AI Agent**, **Spring Boot Backend**, **React/Nginx Frontend**):

```bash
# 1. Optional: copy and customize environment variables (works out of the box with defaults)
cp .env.example .env

# 2. Build and start all services
docker compose up --build
```

Open **http://localhost:3000** in your browser.

> **Ports & Security Note:** PostgreSQL binds to `127.0.0.1:5433` (configurable via `POSTGRES_HOST_PORT` to avoid conflicting with a local PostgreSQL on `5432`) and the Python AI Agent binds to `127.0.0.1:8001`. For public deployments, override `POSTGRES_PASSWORD`, set `DATABASE_ENDPOINTS_ENABLED=false`, and optionally set `APP_API_KEY` in `.env` (see [`.env.example`](.env.example)).

<details>
<summary><strong>Option 2: Local Development (Manual Setup)</strong></summary>

#### 1. Start the Python FastAPI AI Agent (Port `8001`)
```powershell
cd ai-agent
python -m venv .venv
.\.venv\Scripts\pip.exe install -r requirements.txt
.\.venv\Scripts\uvicorn.exe main:app --port 8001 --reload
```
*(Optional)* Override LLM settings in `ai-agent/.env`:
```env
LM_STUDIO_BASE_URL=http://localhost:1234/v1
LM_STUDIO_MODEL=raise-qwen3-4b-ft-v2
LLM_TIMEOUT_SECONDS=120
REQUEST_TIMEOUT_SECONDS=300
```

#### 2. Start the Spring Boot Backend (Port `8080`)
*(Optional)* Enable PostgreSQL persistence via gitignored `raise-data-quality/raise-data-quality/src/main/resources/application-local.properties` (falls back to in-memory storage if omitted):
```properties
session.db.url=jdbc:postgresql://localhost:5432/raise_dq
session.db.username=postgres
session.db.password=your_password
```
```powershell
cd raise-data-quality\raise-data-quality
.\mvnw.cmd spring-boot:run
```

#### 3. Start the React Frontend (Port `5173`)
```powershell
cd raise-data-quality-frontend
npm install
npm run dev
```

Open **http://localhost:5173** in your browser.

</details>

---

## Main API Endpoints

| Method & Endpoint | Description |
| :--- | :--- |
| `POST /api/ai/agent/upload` | Upload CSV (+ optional `metadata` / `madmp` JSON) and create a session |
| `POST /api/ai/agent/assess/{sessionId}` | Run the 3-phase autonomous data quality assessment |
| `POST /api/ai/agent/chat` | Interactive Q&A with server-side chat history and tool trace |
| `GET /api/ai/agent/datasets/{sessionId}/preview` | Stream first `N` rows from disk for UI table preview & highlighting |
| `GET /api/ai/agent/sessions` | List active analysis sessions |
| `DELETE /api/ai/agent/datasets/{sessionId}` | Delete session across Spring Boot, disk storage, and Python memory |
| `POST /api/schema/suggest` | LLM-assisted maDMP `payload_schema` generation |
| `POST /api/schema/suggest/session/{sessionId}` | Generate a maDMP `payload_schema` directly from an active session |
| `POST /api/database/connect` | Inspect external PostgreSQL/MySQL/MariaDB metadata (toggleable via `DATABASE_ENDPOINTS_ENABLED`) |
| `POST /api/database/quality-check` | Run the full quality audit on a selected database table |
| `GET /api/health` | Service health check |

---

## Repository Structure

```text
raise-ai-data-quality/
├── raise-data-quality-frontend/   # React 19 + Vite UI (Quality Inspector, AI Chat, maDMP Editor)
├── raise-data-quality/            # Spring Boot 4.1.1 (Java 21) API Gateway & Session Persistence
├── ai-agent/                      # Python 3.12 FastAPI AI Agent, 20 tools & verification gate
├── benchmarks/                    # Ground-truth datasets & automated evaluation runner
├── finetuning/                    # QLoRA JSONL dataset generator & training notebook (Qwen3-4B)
├── docs/                          # Architecture boundaries, API contracts & UI screenshots
├── .github/workflows/             # GitHub Actions CI pipeline (Pytest & JUnit)
└── docker-compose.yml             # 4-service Docker Compose stack
```

---

## Testing & Benchmarks

### Ground-Truth Evaluation Results

Evaluated against 4 curated ground-truth datasets (including a clean negative control to test for LLM hallucinations) with the local `Qwen3-4B` model and the `verify_findings` gate enabled — achieving **1.00 precision (0 false positives)** across all runs:

| Dataset | Expected | Predicted | False Positives | Precision | Recall | F1 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `01_iris_semantic` | 3 | 3 | 0 | 1.00 | 1.00 | **1.00** |
| `02_clinical_patients` | 3 | 2 | 0 | 1.00 | 0.67 | **0.80** |
| `03_hr_privacy_dups` | 2 | 1 | 0 | 1.00 | 0.50 | **0.67** |
| `04_clean_control` *(negative control)* | 0 | 0 | 0 | — | — | **Pass (0 FP)** |

> Full metrics and execution timings are available in [`benchmarks/REPORT.md`](benchmarks/REPORT.md).

### Running Tests & Benchmarks

```powershell
# Python AI Agent (Pytest)
cd ai-agent
.\.venv\Scripts\python.exe -m pytest tests/test_api_and_assessment.py tests/test_tools_and_sessions.py -v

# Spring Boot Backend (JUnit / Maven)
cd raise-data-quality\raise-data-quality
.\mvnw.cmd test

# Ground-Truth Evaluation Suite (requires Python agent + LM Studio running)
cd benchmarks
..\ai-agent\.venv\Scripts\python.exe run_benchmark.py
```

---

## Academic Context

Developed as a B.Sc. thesis project in Applied Informatics at the **University of Macedonia (UoM)** for the **RAISE Suite**.
