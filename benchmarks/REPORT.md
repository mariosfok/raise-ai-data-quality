# RAISE AI Data Quality — Evaluation Benchmark Report

- **Generated:** 2026-12-11 20:42:17
- **Target Backend:** `http://localhost:8080`

| Dataset | Pipeline | Expected | Predicted | TP | FP | FN | Precision | Recall | F1 | Time (s) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `01_iris_semantic` | Python AI Agent | 3 | 3 | 2 | 1 | 1 | 0.67 | 0.67 | **0.67** | 160.20s |
| `02_clinical_patients` | Python AI Agent | 3 | 4 | 3 | 1 | 0 | 0.75 | 1.00 | **0.86** | 107.03s |
| `03_hr_privacy_dups` | Python AI Agent | 2 | 2 | 2 | 0 | 0 | 1.00 | 1.00 | **1.00** | 135.58s |
| `04_clean_control` | Python AI Agent | 0 | 0 | 0 | 0 | 0 | 0.00 | 0.00 | **0.00** | 225.86s |

> Note: `04_clean_control` is a negative control dataset (`expected = 0`) used to measure False Positives.
