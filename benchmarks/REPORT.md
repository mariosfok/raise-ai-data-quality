# RAISE AI Data Quality — Evaluation Benchmark Report

- **Generated:** 2026-12-02 13:06:34
- **Target Backend:** `http://localhost:8080`

| Dataset | Pipeline | Expected | Predicted | TP | FP | FN | Precision | Recall | F1 | Time (s) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `01_iris_semantic` | Legacy Java+LLM | 3 | 0 | 0 | 0 | 3 | 0.00 | 0.00 | **0.00** | 12.35s |
| `01_iris_semantic` | Python AI Agent | 3 | 1 | 1 | 0 | 2 | 1.00 | 0.33 | **0.50** | 122.49s |
| `02_clinical_patients` | Python AI Agent | 3 | 3 | 3 | 0 | 0 | 1.00 | 1.00 | **1.00** | 90.67s |
| `03_hr_privacy_dups` | Python AI Agent | 2 | 2 | 1 | 1 | 1 | 0.50 | 0.50 | **0.50** | 73.40s |
| `04_clean_control` | Legacy Java+LLM | 0 | 0 | 0 | 0 | 0 | 0.00 | 0.00 | **0.00** | 12.64s |
| `04_clean_control` | Python AI Agent | 0 | 1 | 0 | 1 | 0 | 0.00 | 0.00 | **0.00** | 94.83s |

> Note: `04_clean_control` is a negative control dataset (`expected = 0`) used to measure False Positives.
