# RAISE AI Agent — Python Analysis Tools Layer

Modular, non-destructive Python Data Quality & Analysis Tools layer designed for OpenAI-compatible Function Calling with local LLMs (Qwen3-4B via LM Studio) inside the RAISE Suite full-stack architecture.

## Directory Structure

```text
python-ai-service/
├── main.py                              # FastAPI endpoints
├── config.py                            # LM Studio configuration (compatible with your existing config.py)
├── requirements.txt                     # Python dependencies
├── README.md                            # Setup & usage guide
├── services/
│   ├── __init__.py
│   ├── dataset_analyzer.py              # Initial dataset profiling
│   ├── analysis_tools.py                # Backwards-compatible facade
│   ├── llm_client.py                    # LM Studio client, tool-calling loop & guards
│   └── tools/
│       ├── __init__.py                  # OpenAI Function Calling definitions & execution registry
│       ├── core.py                      # Validation, type inference, JSON serialization, truncation
│       ├── profiling.py                 # Category A: Dataset Profiling
│       ├── quality.py                   # Category B: Data Quality Analysis (incl. Schema/maDMP)
│       ├── statistics.py                # Category C: Statistical Analysis
│       ├── anomalies.py                 # Category D: Anomaly Detection (IQR, Z-score, Isolation Forest)
│       ├── cleaning.py                  # Category E: Non-destructive Data Cleaning Assistance
│       └── support.py                   # Category F: Analysis Support & Cross-column Reasoning
└── tests/
    ├── __init__.py
    ├── conftest.py
    ├── test_profiling_and_quality.py
    ├── test_stats_and_anomalies.py
    ├── test_cleaning_and_support.py
    └── test_integration.py
```

## Setup & Execution

1. **Create virtual environment & install dependencies:**
   ```bash
   python -m venv .venv
   source .venv/bin/activate  # Windows: .venv\Scripts\activate
   pip install -r requirements.txt
   ```

2. **Run test suite:**
   ```bash
   pytest -v
   ```

3. **Start LM Studio Local Server:**
   - Load `Qwen3-4B` in LM Studio and start the OpenAI-compatible server at `http://localhost:1234/v1`.
   - Update `config.py` (or `.env`) if your model identifier or port differs.

4. **Run FastAPI service:**
   ```bash
   uvicorn main:app --host 0.0.0.0 --port 8001 --reload
   ```
