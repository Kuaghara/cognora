"""Tests for ai_db migration discovery and execution."""

from __future__ import annotations

import hashlib
from collections.abc import Sequence
from pathlib import Path
from typing import Any

import pytest
from app.database.migrations import (
    DatabaseConfigurationError,
    DuplicateMigrationVersionError,
    InvalidMigrationFilenameError,
    MigrationChecksumMismatchError,
    apply_migrations,
    calculate_checksum,
    load_migrations,
    parse_migration_filename,
    parse_mysql_dsn,
    run_migrations,
)


class FakeState:
    def __init__(self, applied: dict[int, str] | None = None) -> None:
        self.applied = {} if applied is None else dict(applied)
        self.executions: list[tuple[str, Sequence[object] | None]] = []
        self.commits = 0
        self.rollbacks = 0
        self.cursor_closed = False


class FakeCursor:
    def __init__(self, state: FakeState) -> None:
        self._state = state
        self._row: tuple[object, ...] | None = None
        self._rows: tuple[tuple[object, ...], ...] = ()

    def execute(self, query: str, args: Sequence[object] | None = None) -> Any:
        normalized = " ".join(query.upper().split())
        self._state.executions.append((query, args))
        self._row = None
        self._rows = ()

        if normalized.startswith(("SELECT GET_LOCK", "SELECT RELEASE_LOCK")):
            self._row = (1,)
        elif normalized.startswith("SELECT VERSION, CHECKSUM FROM SCHEMA_MIGRATIONS"):
            self._rows = tuple(
                (version, checksum) for version, checksum in sorted(self._state.applied.items())
            )
        elif normalized.startswith("INSERT INTO SCHEMA_MIGRATIONS"):
            assert args is not None
            version = int(args[0])
            checksum = str(args[2])
            self._state.applied[version] = checksum
        return 0

    def fetchone(self) -> Sequence[object] | None:
        return self._row

    def fetchall(self) -> Sequence[Sequence[object]]:
        return self._rows

    def close(self) -> None:
        self._state.cursor_closed = True


class FakeConnection:
    def __init__(self, state: FakeState) -> None:
        self._state = state

    def cursor(self) -> FakeCursor:
        return FakeCursor(self._state)

    def commit(self) -> None:
        self._state.commits += 1

    def rollback(self) -> None:
        self._state.rollbacks += 1

    def close(self) -> None:
        pass


def _write_migration(directory: Path, filename: str, sql: str) -> Path:
    path = directory / filename
    path.write_text(sql, encoding="utf-8")
    return path


def test_parse_migration_filename() -> None:
    assert parse_migration_filename("0007_add_indexes.sql") == (7, "add_indexes")

    with pytest.raises(InvalidMigrationFilenameError, match="expected"):
        parse_migration_filename("0007.sql")
    with pytest.raises(InvalidMigrationFilenameError, match="expected"):
        parse_migration_filename("0007-Add-Indexes.sql")


def test_checksum_is_sha256() -> None:
    content = b"CREATE TABLE example (id INT);\n"

    assert calculate_checksum(content) == hashlib.sha256(content).hexdigest()


def test_load_migrations_rejects_duplicate_versions(tmp_path: Path) -> None:
    _write_migration(tmp_path, "0001_first.sql", "SELECT 1;")
    _write_migration(tmp_path, "0001_second.sql", "SELECT 2;")

    with pytest.raises(DuplicateMigrationVersionError, match="duplicate migration version 1"):
        load_migrations(tmp_path)


def test_run_migrations_applies_in_version_order_and_is_idempotent(tmp_path: Path) -> None:
    _write_migration(tmp_path, "0010_last.sql", "CREATE TABLE table_last (id INT);")
    _write_migration(tmp_path, "0002_first.sql", "CREATE TABLE table_first (id INT);")
    state = FakeState()
    connection = FakeConnection(state)

    first = run_migrations(connection, tmp_path)
    second = run_migrations(connection, tmp_path)

    assert first.applied_versions == (2, 10)
    assert first.skipped_versions == ()
    assert second.applied_versions == ()
    assert second.skipped_versions == (2, 10)

    ddl_order = [query for query, _ in state.executions if query.startswith("CREATE TABLE table_")]
    assert ddl_order == [
        "CREATE TABLE table_first (id INT)",
        "CREATE TABLE table_last (id INT)",
    ]
    inserts = [
        args
        for query, args in state.executions
        if query.startswith("INSERT INTO schema_migrations")
    ]
    assert [args[0] for args in inserts if args is not None] == [2, 10]
    assert state.cursor_closed is True


def test_run_migrations_rejects_changed_applied_checksum(tmp_path: Path) -> None:
    _write_migration(tmp_path, "0001_initial.sql", "SELECT 1;")
    state = FakeState(applied={1: "0" * 64})

    with pytest.raises(MigrationChecksumMismatchError, match="checksum mismatch"):
        run_migrations(FakeConnection(state), tmp_path)


def test_apply_migrations_requires_ai_db_dsn() -> None:
    with pytest.raises(DatabaseConfigurationError, match="AI_DB_DSN"):
        apply_migrations(environ={})


def test_parse_go_style_and_url_dsns_without_exposing_password() -> None:
    go_style = parse_mysql_dsn(
        "ai_user:secret@tcp(ai-mysql:3306)/ai_db?parseTime=true&charset=utf8mb4&loc=UTC"
    )
    url_style = parse_mysql_dsn("mysql://ai_user:secret@db.example:3307/ai_db?charset=utf8mb4")

    assert (go_style.host, go_style.port, go_style.database) == ("ai-mysql", 3306, "ai_db")
    assert (url_style.host, url_style.port, url_style.database) == (
        "db.example",
        3307,
        "ai_db",
    )
    assert "secret" not in repr(go_style)
    assert "secret" not in repr(url_style)
