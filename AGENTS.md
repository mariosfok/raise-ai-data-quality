# AGENTS.md

## Project snapshot

This repository contains a small Spring Boot backend for CSV validation and AI-assisted data quality analysis.

- Repo root: `raise-ai-data-quality/`
- Actual Maven module: `raise-ai-data-quality/raise-data-quality/raise-data-quality/`
- Java version: 21
- Spring Boot version: 4.1.1
- Base package: `raise_data_quality` (note the underscore, not a hyphen)

## Repository layout

Key files and directories:

- `raise-data-quality/raise-data-quality/src/main/java/raise_data_quality/RaiseDataQualityApplication.java` — app entry point
- `raise-data-quality/raise-data-quality/src/main/java/raise_data_quality/controller/` — REST controllers
- `raise-data-quality/raise-data-quality/src/main/java/raise_data_quality/service/AiService.java` — AI integration service
- `raise-data-quality/raise-data-quality/src/test/java/raise_data_quality/controller/DatasetControllerTest.java` — integration-like controller test
- `raise-data-quality/raise-data-quality/target/` — generated build output; do not edit
- `README.md` — minimal project description only; it does not contain project conventions

## Architecture and request flow

The codebase currently has a very small controller/service split:

- `HealthController` exposes `GET /api/health` and returns a simple status map.
- `DatasetController` exposes `POST /api/datasets/upload` and expects a multipart `file` upload.
- `DatasetController` validates the file before parsing:
  - rejects empty uploads
  - only accepts `.csv` files
  - requires a non-empty header row
  - rejects rows whose column count does not match the header count
- Successful parsing returns a JSON map with keys such as `status`, `filename`, `columns`, `rowCount`, and `rows`.

The AI layer is present but not yet fully wired into the REST flow:

- `AiService` builds a `RestClient` against `http://localhost:1234`
- it posts to `/v1/chat/completions` using the model `qwen/qwen3-vl-8b`
- it sends a system prompt instructing the model to analyze CSV data in Greek and describe missing values / invalid types without inventing corrected values

## Build and test commands

Run commands from the Maven module directory:

```bash
cd raise-ai-data-quality/raise-data-quality/raise-data-quality
./mvnw test
./mvnw spring-boot:run
```

On Windows PowerShell, use `mvnw.cmd` instead of `./mvnw`:

```powershell
cd raise-ai-data-quality\raise-data-quality\raise-data-quality
mvnw.cmd test
mvnw.cmd spring-boot:run
```

Common local endpoints:

- `http://localhost:8080/api/health`
- `POST http://localhost:8080/api/datasets/upload` with multipart form field `file`

## Coding conventions to follow in this repo

- Keep the Spring MVC controller pattern used here: REST controller classes under `controller/`, plain `@RequestMapping` namespaces, and direct request validation in the controller.
- Prefer `Map<String, Object>` / `Map<String, String>` return payloads for lightweight JSON responses instead of creating DTO classes unless the API clearly grows.
- Use `ResponseStatusException` for validation failures and HTTP-level errors; this is the current pattern in `DatasetController`.
- Follow the package naming already present in the project (`raise_data_quality.*`), not the package name used in `AiService` (`gr.thesis.raisedataquality.service`), which appears stale.

## Important gotchas

- The controller test currently expects fields named `fileName` and `sizeBytes`, but the actual controller response uses `filename` and `rowCount`/`rows`. The test is likely stale and may fail until it is aligned with the controller.
- `AiService.java` lives in a different package namespace than the rest of the app (`gr.thesis.raisedataquality.service` vs `raise_data_quality.service`). This mismatch is likely a remnant of an earlier project name and may require attention if the service is added to the app wiring or used in a refactor.
- Generated files in `target/` should be ignored during edits and code review.

