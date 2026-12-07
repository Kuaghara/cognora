"""Prefixed ID and deterministic privacy/dedup hashing helpers."""

from __future__ import annotations

import hashlib
import json
import uuid


def new_id(prefix: str) -> str:
    """Generate a compact lowercase hex ID with a domain prefix."""
    clean = prefix.strip().rstrip("-_")
    raw = uuid.uuid4().hex[:16]
    return f"{clean}-{raw}" if clean else raw


def hash_user_id(user_id: str) -> str:
    """Return a non-reversible anonymized user identifier for LLM APIs."""
    if not user_id.strip():
        return "anon"
    digest = hashlib.sha256(user_id.strip().encode("utf-8")).hexdigest()[:24]
    return f"u_{digest}"


def hash_json(payload: object) -> str:
    """Compute a stable SHA-256 hex digest for JSON-serializable arguments."""
    encoded = json.dumps(
        payload,
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
    ).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()
