"""Versioned MySQL migrations for the ai-service database.

The runner intentionally uses only PyMySQL: it can be called by the service
startup path, an operator command, or tests with an injected connection. DDL in
MySQL is auto-committing, so migrations must remain safe to retry after a partial
failure. The initial schema uses ``CREATE TABLE IF NOT EXISTS`` accordingly.
"""

from __future__ import annotations

import hashlib
import os
import re
from collections.abc import Mapping, Sequence
from contextlib import suppress
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Protocol, cast
from urllib.parse import parse_qsl, unquote, urlsplit

import pymysql

MIGRATION_FILENAME_PATTERN = re.compile(r"^(?P<version>[0-9]{4,})_(?P<name>[a-z][a-z0-9_]*)\.sql$")
DEFAULT_MIGRATIONS_DIR = Path(__file__).resolve().parents[2] / "migrations"
MIGRATION_LOCK_NAME = "zhijian:ai_db:migrations"
MIGRATION_LOCK_TIMEOUT_SECONDS = 30

_SCHEMA_MIGRATIONS_SQL = """
CREATE TABLE IF NOT EXISTS schema_migrations (
    version BIGINT UNSIGNED NOT NULL,
    name VARCHAR(191) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    checksum CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    applied_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
"""

_ALLOWED_DSN_PARAMETERS = frozenset(
    {
        "autocommit",
        "charset",
        "loc",
        "parseTime",
        "readTimeout",
        "timeout",
        "writeTimeout",
    }
)
_DATABASE_PATTERN = re.compile(r"^[A-Za-z0-9_]+$")
_GO_DSN_PATTERN = re.compile(
    r"^(?P<credentials>.+)@tcp\((?P<address>[^()]+)\)/"
    r"(?P<database>[^?/]+)(?:\?(?P<query>.*))?$"
)


class MigrationError(RuntimeError):
    """Base class for migration discovery, validation, and execution errors."""


class DatabaseConfigurationError(MigrationError):
    """The database DSN is absent or cannot be validated safely."""


class InvalidMigrationFilenameError(MigrationError):
    """A migration filename does not follow the versioned naming convention."""


class DuplicateMigrationVersionError(MigrationError):
    """Two migration files declare the same numeric version."""


class MigrationChecksumMismatchError(MigrationError):
    """An applied migration file changed after it was recorded."""


class MigrationLockError(MigrationError):
    """Another process holds the migration lock for too long."""


class MigrationExecutionError(MigrationError):
    """A migration statement failed; the original exception remains the cause."""


@dataclass(frozen=True)
class Migration:
    """One validated migration file."""

    version: int
    name: str
    path: Path
    checksum: str
    sql: str


@dataclass(frozen=True)
class MigrationResult:
    """Versions applied or skipped during one migration run."""

    applied_versions: tuple[int, ...]
    skipped_versions: tuple[int, ...]


@dataclass(frozen=True)
class MysqlConnectionSettings:
    """Validated connection values derived from AI_DB_DSN."""

    host: str
    port: int
    user: str
    password: str = field(repr=False)
    database: str
    charset: str = "utf8mb4"
    connect_timeout: int = 10

    def connect_kwargs(self) -> dict[str, object]:
        """Return keyword arguments accepted by PyMySQL."""

        return {
            "host": self.host,
            "port": self.port,
            "user": self.user,
            "password": self.password,
            "database": self.database,
            "charset": self.charset,
            "connect_timeout": self.connect_timeout,
            "autocommit": False,
        }


class MigrationCursor(Protocol):
    """Cursor operations used by the migration runner."""

    def execute(self, query: str, args: Sequence[object] | None = None) -> Any: ...

    def fetchone(self) -> Sequence[object] | None: ...

    def fetchall(self) -> Sequence[Sequence[object]]: ...

    def close(self) -> None: ...


class MigrationConnection(Protocol):
    """Connection boundary kept small so tests can inject a fake."""

    def cursor(self) -> MigrationCursor: ...

    def commit(self) -> None: ...

    def rollback(self) -> None: ...

    def close(self) -> None: ...


def parse_migration_filename(path: str | Path) -> tuple[int, str]:
    """Parse ``<version>_<name>.sql`` into its numeric version and name."""

    filename = Path(path).name
    match = MIGRATION_FILENAME_PATTERN.fullmatch(filename)
    if match is None:
        raise InvalidMigrationFilenameError(
            f"invalid migration filename {filename!r}; expected 0001_name.sql"
        )

    version = int(match.group("version"))
    if version <= 0:
        raise InvalidMigrationFilenameError("migration version must be greater than zero")
    return version, match.group("name")


def calculate_checksum(content: bytes) -> str:
    """Return the SHA-256 checksum used by schema_migrations."""

    return hashlib.sha256(content).hexdigest()


def load_migrations(directory: str | Path = DEFAULT_MIGRATIONS_DIR) -> tuple[Migration, ...]:
    """Load, validate, and sort every SQL migration in a directory."""

    migrations_dir = Path(directory)
    if not migrations_dir.is_dir():
        raise MigrationError(f"migrations directory not found: {migrations_dir}")

    migrations: list[Migration] = []
    versions: dict[int, Path] = {}
    for path in sorted(migrations_dir.glob("*.sql"), key=lambda item: item.name):
        version, name = parse_migration_filename(path)
        existing = versions.get(version)
        if existing is not None:
            raise DuplicateMigrationVersionError(
                f"duplicate migration version {version}: {existing.name} and {path.name}"
            )
        versions[version] = path

        content = path.read_bytes()
        try:
            sql = content.decode("utf-8")
        except UnicodeDecodeError as exc:
            raise MigrationError(f"migration is not valid UTF-8: {path.name}") from exc
        if not split_sql_statements(sql):
            raise MigrationError(f"migration contains no executable statements: {path.name}")

        migrations.append(
            Migration(
                version=version,
                name=name,
                path=path,
                checksum=calculate_checksum(content),
                sql=sql,
            )
        )

    migrations.sort(key=lambda item: item.version)
    return tuple(migrations)


def split_sql_statements(sql: str) -> tuple[str, ...]:
    """Split a migration file without treating semicolons in quotes/comments as separators."""

    statements: list[str] = []
    buffer: list[str] = []
    quote: str | None = None
    index = 0

    while index < len(sql):
        character = sql[index]
        next_character = sql[index + 1] if index + 1 < len(sql) else ""

        if quote is not None:
            buffer.append(character)
            if character == "\\" and index + 1 < len(sql):
                index += 1
                buffer.append(sql[index])
            elif character == quote:
                if next_character == quote:
                    index += 1
                    buffer.append(next_character)
                else:
                    quote = None
            index += 1
            continue

        if character in {"'", '"', "`"}:
            quote = character
            buffer.append(character)
            index += 1
            continue

        if (
            character == "-"
            and next_character == "-"
            and (index + 2 >= len(sql) or sql[index + 2].isspace())
        ):
            index += 2
            while index < len(sql) and sql[index] != "\n":
                index += 1
            buffer.append(" ")
            continue

        if character == "#":
            index += 1
            while index < len(sql) and sql[index] != "\n":
                index += 1
            buffer.append(" ")
            continue

        if character == "/" and next_character == "*":
            end = sql.find("*/", index + 2)
            if end == -1:
                raise MigrationError("unterminated block comment in migration")
            index = end + 2
            buffer.append(" ")
            continue

        if character == ";":
            statement = "".join(buffer).strip()
            if statement:
                statements.append(statement)
            buffer.clear()
            index += 1
            continue

        buffer.append(character)
        index += 1

    if quote is not None:
        raise MigrationError("unterminated quoted string in migration")

    statement = "".join(buffer).strip()
    if statement:
        statements.append(statement)
    return tuple(statements)


def parse_mysql_dsn(dsn: str) -> MysqlConnectionSettings:
    """Validate a Go-style MySQL DSN or a ``mysql://`` URL without echoing secrets."""

    if not isinstance(dsn, str) or not dsn.strip():
        raise DatabaseConfigurationError("AI_DB_DSN is not set")

    value = dsn.strip()
    try:
        if value.startswith(("mysql://", "mysql+pymysql://")):
            settings = _parse_url_dsn(value)
        else:
            settings = _parse_go_dsn(value)
    except DatabaseConfigurationError:
        raise
    except (ValueError, UnicodeError) as exc:
        raise DatabaseConfigurationError("AI_DB_DSN is malformed") from exc

    _validate_connection_settings(settings)
    return settings


def _parse_url_dsn(value: str) -> MysqlConnectionSettings:
    parsed = urlsplit(value)
    if parsed.scheme not in {"mysql", "mysql+pymysql"}:
        raise DatabaseConfigurationError("AI_DB_DSN must use mysql:// or mysql+pymysql://")
    if parsed.fragment:
        raise DatabaseConfigurationError("AI_DB_DSN must not contain a fragment")

    host = parsed.hostname or ""
    port = parsed.port or 3306
    user = unquote(parsed.username or "")
    password = unquote(parsed.password or "")
    database = unquote(parsed.path.lstrip("/"))
    if not host or not user or not password or not database or "/" in database:
        raise DatabaseConfigurationError(
            "AI_DB_DSN must include user, password, host, and database"
        )

    charset = _parse_dsn_query(parsed.query)
    return MysqlConnectionSettings(
        host=host,
        port=port,
        user=user,
        password=password,
        database=database,
        charset=charset,
    )


def _parse_go_dsn(value: str) -> MysqlConnectionSettings:
    match = _GO_DSN_PATTERN.fullmatch(value)
    if match is None:
        raise DatabaseConfigurationError("AI_DB_DSN must use user:password@tcp(host:port)/database")

    credentials = match.group("credentials")
    address = match.group("address")
    if ":" not in credentials:
        raise DatabaseConfigurationError("AI_DB_DSN must include a password")
    user, password = credentials.split(":", 1)
    user = unquote(user)
    password = unquote(password)
    host, port_text = _split_host_port(address)
    database = unquote(match.group("database"))
    charset = _parse_dsn_query(match.group("query") or "")

    try:
        port = int(port_text)
    except ValueError as exc:
        raise DatabaseConfigurationError("AI_DB_DSN port must be numeric") from exc

    return MysqlConnectionSettings(
        host=host,
        port=port,
        user=user,
        password=password,
        database=database,
        charset=charset,
    )


def _split_host_port(address: str) -> tuple[str, str]:
    if address.startswith("["):
        closing = address.find("]")
        if closing == -1 or closing + 1 >= len(address) or address[closing + 1] != ":":
            raise DatabaseConfigurationError("AI_DB_DSN has an invalid host and port")
        return address[1:closing], address[closing + 2 :]

    if ":" not in address:
        raise DatabaseConfigurationError("AI_DB_DSN must include a port")
    return tuple(address.rsplit(":", 1))  # type: ignore[return-value]


def _parse_dsn_query(query: str) -> str:
    if not query:
        return "utf8mb4"

    try:
        pairs = parse_qsl(query, keep_blank_values=True)
    except ValueError as exc:
        raise DatabaseConfigurationError("AI_DB_DSN query is malformed") from exc

    charset = "utf8mb4"
    for key, item in pairs:
        if key not in _ALLOWED_DSN_PARAMETERS:
            raise DatabaseConfigurationError(f"AI_DB_DSN contains unsupported parameter: {key}")
        if key == "charset":
            charset = item
    if charset != "utf8mb4":
        raise DatabaseConfigurationError("AI_DB_DSN charset must be utf8mb4")
    return charset


def _validate_connection_settings(settings: MysqlConnectionSettings) -> None:
    if not settings.host or any(character.isspace() for character in settings.host):
        raise DatabaseConfigurationError("AI_DB_DSN host is invalid")
    if not 1 <= settings.port <= 65535:
        raise DatabaseConfigurationError("AI_DB_DSN port must be between 1 and 65535")
    if not settings.user or any(character in settings.user for character in ":@/"):
        raise DatabaseConfigurationError("AI_DB_DSN user is invalid")
    if not settings.password or any(character in settings.password for character in "\r\n\0"):
        raise DatabaseConfigurationError("AI_DB_DSN password is invalid")
    if _DATABASE_PATTERN.fullmatch(settings.database) is None:
        raise DatabaseConfigurationError("AI_DB_DSN database name is invalid")


def run_migrations(
    connection: MigrationConnection,
    directory: str | Path = DEFAULT_MIGRATIONS_DIR,
) -> MigrationResult:
    """Apply pending migrations through an injected connection."""

    migrations = load_migrations(directory)
    cursor = connection.cursor()
    lock_acquired = False
    try:
        cursor.execute(
            "SELECT GET_LOCK(%s, %s)",
            (MIGRATION_LOCK_NAME, MIGRATION_LOCK_TIMEOUT_SECONDS),
        )
        lock_row = cursor.fetchone()
        if lock_row is None or int(lock_row[0]) != 1:
            raise MigrationLockError("timed out waiting for the ai_db migration lock")
        lock_acquired = True

        cursor.execute(_SCHEMA_MIGRATIONS_SQL)
        connection.commit()

        cursor.execute("SELECT version, checksum FROM schema_migrations ORDER BY version")
        applied = {int(row[0]): str(row[1]).lower() for row in cursor.fetchall()}

        for migration in migrations:
            recorded_checksum = applied.get(migration.version)
            if recorded_checksum is not None and recorded_checksum != migration.checksum:
                raise MigrationChecksumMismatchError(
                    f"checksum mismatch for applied migration {migration.version}:{migration.name}"
                )

        applied_versions: list[int] = []
        skipped_versions: list[int] = []
        for migration in migrations:
            if migration.version in applied:
                skipped_versions.append(migration.version)
                continue

            try:
                for statement in split_sql_statements(migration.sql):
                    cursor.execute(statement)
                cursor.execute(
                    "INSERT INTO schema_migrations (version, name, checksum) VALUES (%s, %s, %s)",
                    (migration.version, migration.name, migration.checksum),
                )
                connection.commit()
            except Exception as exc:
                connection.rollback()
                raise MigrationExecutionError(
                    f"failed to apply migration {migration.version}:{migration.name}"
                ) from exc
            applied_versions.append(migration.version)

        return MigrationResult(
            applied_versions=tuple(applied_versions),
            skipped_versions=tuple(skipped_versions),
        )
    finally:
        if lock_acquired:
            with suppress(Exception):
                cursor.execute("SELECT RELEASE_LOCK(%s)", (MIGRATION_LOCK_NAME,))
        cursor.close()


def apply_migrations(
    *,
    dsn: str | None = None,
    directory: str | Path = DEFAULT_MIGRATIONS_DIR,
    environ: Mapping[str, str] | None = None,
) -> MigrationResult:
    """Open PyMySQL from AI_DB_DSN and run all pending migrations."""

    environment = os.environ if environ is None else environ
    selected_dsn = dsn if dsn is not None else environment.get("AI_DB_DSN")
    if selected_dsn is None or not selected_dsn.strip():
        raise DatabaseConfigurationError("AI_DB_DSN is not set")

    settings = parse_mysql_dsn(selected_dsn)
    connection = cast(MigrationConnection, pymysql.connect(**settings.connect_kwargs()))
    try:
        return run_migrations(connection, directory)
    finally:
        connection.close()


def main() -> int:
    """Run migrations as ``python -m app.database.migrations``."""

    try:
        result = apply_migrations()
    except MigrationError as exc:
        print(f"ai_db migration failed: {exc}")
        return 1

    applied = ",".join(str(version) for version in result.applied_versions) or "none"
    skipped = ",".join(str(version) for version in result.skipped_versions) or "none"
    print(f"ai_db migrations complete: applied={applied} skipped={skipped}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
