"""In-memory storage of the datasets that Spring Boot uploads.

Every session has a time-to-live (TTL): if nobody uses it for
`ttl_seconds`, it is removed automatically. This prevents memory leaks
when Spring Boot forgets (or fails) to delete a session.
"""

from __future__ import annotations

import threading
import time
from dataclasses import dataclass, field
from typing import Any

import pandas as pd


@dataclass
class DatasetSession:
    session_id: str
    filename: str
    dataframe: pd.DataFrame
    schema_definition: dict[str, Any] | None = None
    metadata: dict[str, Any] | None = None
    created_at: float = field(default_factory=time.time)
    last_accessed: float = field(default_factory=time.monotonic)
    # Results of tools already executed for this dataset (tool signature -> result).
    # The dataset never changes, so the same tool call always gives the same result.
    tool_cache: dict[str, Any] = field(default_factory=dict)
    # Last report produced by /assess (reused as context by /chat).
    last_assessment: dict[str, Any] | None = None

    def touch(self) -> None:
        self.last_accessed = time.monotonic()


class SessionStore:
    def __init__(self, ttl_seconds: float) -> None:
        self._ttl_seconds = ttl_seconds
        self._sessions: dict[str, DatasetSession] = {}
        self._lock = threading.Lock()

    def add(self, session: DatasetSession) -> None:
        """Store a new session. Raises KeyError if the id is already used."""
        self.cleanup_expired()
        with self._lock:
            if session.session_id in self._sessions:
                raise KeyError(session.session_id)
            self._sessions[session.session_id] = session

    def get(self, session_id: str) -> DatasetSession | None:
        self.cleanup_expired()
        with self._lock:
            session = self._sessions.get(session_id.strip())
        if session is not None:
            session.touch()
        return session

    def delete(self, session_id: str) -> bool:
        with self._lock:
            return self._sessions.pop(session_id.strip(), None) is not None

    def cleanup_expired(self) -> int:
        """Remove sessions idle for longer than the TTL. Returns how many were removed."""
        limit = time.monotonic() - self._ttl_seconds
        with self._lock:
            expired = [sid for sid, s in self._sessions.items() if s.last_accessed < limit]
            for sid in expired:
                del self._sessions[sid]
        return len(expired)

    def __len__(self) -> int:
        with self._lock:
            return len(self._sessions)
