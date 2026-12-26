from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """All tunable values of the agent. Each one can be overridden in .env
    (e.g. LLM_TIMEOUT_SECONDS=60)."""

    # --- LM Studio (OpenAI-compatible server) ---
    lm_studio_base_url: str = "http://localhost:1234/v1"
    lm_studio_api_key: str = "lm-studio"
    lm_studio_model: str = "raise-qwen3-4b-ft-v2"

    # --- LLM call behaviour ---
    llm_timeout_seconds: float = 120.0      # max time for ONE LLM call
    llm_max_retries: int = 2                # automatic retries on transient errors or HTTP 429
    llm_max_tokens: int = 1500
    llm_temperature: float = 0.2
    # Append Qwen3's /no_think directive to prompts (set false for Gemini/Llama/cloud models)
    llm_append_no_think: bool = True

    # --- Agent loop limits ---
    chat_max_tool_iterations: int = 8       # tool rounds per chat question
    assess_max_tool_iterations: int = 4     # extra tool rounds in /assess (after the baseline)
    request_timeout_seconds: float = 300.0  # max time for a whole /chat or /assess request

    # --- Context size protection (small local models have small context windows) ---
    max_history_messages: int = 12
    max_tool_result_chars: int = 6000
    max_context_chars: int = 16000
    max_profile_chars: int = 4000           # cap formatted column profile inside system prompt
    max_baseline_chars: int = 8000          # total cap for Phase 1 baseline summary sent to LLM
    max_total_prompt_chars: int = 24000     # hard guard enforced before every LLM API call

    # --- Sessions ---
    session_ttl_minutes: int = 60           # datasets idle longer than this are removed

    # --- Upload limits ---
    max_upload_mb: int = 20                 # max allowed CSV upload size in MB

    log_level: str = "INFO"

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )


settings = Settings()
