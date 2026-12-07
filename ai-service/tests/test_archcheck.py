"""Unit tests for ai-service AST architecture checker."""

from __future__ import annotations

from pathlib import Path

import pytest
from scripts import archcheck


def _write(root: Path, rel: str, content: str) -> Path:
    target = root / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(content, encoding="utf-8")
    return target


def _rules(findings: list[archcheck.Finding]) -> list[tuple[archcheck.Severity, str]]:
    return [(item.severity, item.rule) for item in findings]


def test_split_words_acronym_grouping() -> None:
    assert archcheck.split_words("NewMTLSDialOption") == ["New", "MTLS", "Dial", "Option"]
    assert archcheck.split_words("HTTP2Client") == ["HTTP2", "Client"]
    assert archcheck.split_words("sha256_hash") == ["sha256", "hash"]
    assert archcheck.split_words("__init__") == []
    assert archcheck.split_words("_") == []
    assert archcheck.split_words("ctx") == ["ctx"]
    assert len(archcheck.split_words("build_grpc_async_server_opts")) == 5
    assert len(archcheck.split_words("build_grpc_async_server_with_mtls")) == 6


def test_file_length_limits_and_exemptions(tmp_path: Path) -> None:
    ok_file = _write(tmp_path, "app/ok.py", "x = 1\n" * 399)
    warn_low = _write(tmp_path, "app/warn_low.py", "x = 1\n" * 400)
    warn_high = _write(tmp_path, "app/warn_high.py", "x = 1\n" * 500)
    err_file = _write(tmp_path, "app/too_big.py", "x = 1\n" * 501)
    pb_file = _write(tmp_path, "app/demo_pb2.py", "x = 1\n" * 600)
    test_file = _write(tmp_path, "tests/test_big.py", "x = 1\n" * 600)

    assert archcheck.check_file(ok_file, tmp_path) == []
    assert _rules(archcheck.check_file(warn_low, tmp_path)) == [
        (archcheck.Severity.WARN, "file-length")
    ]
    assert _rules(archcheck.check_file(warn_high, tmp_path)) == [
        (archcheck.Severity.WARN, "file-length")
    ]
    assert _rules(archcheck.check_file(err_file, tmp_path)) == [
        (archcheck.Severity.ERROR, "file-length")
    ]
    assert archcheck.check_file(pb_file, tmp_path) == []
    assert archcheck.check_file(test_file, tmp_path) == []


def test_function_length_statements_and_complexity(tmp_path: Path) -> None:
    warn_body = "def warn_fn() -> int:\n" + ("    # pad\n" * 49) + "    return 1\n"
    err_body = "def err_fn() -> int:\n" + ("    # pad\n" * 59) + "    return 1\n"
    many_stmts = "def stmt_fn() -> int:\n" + ("    x = 1\n" * 45) + "    return x\n"
    branches = "".join(f"    if x == {i}:\n        return {i}\n" for i in range(12))
    complex_fn = f"def branch_fn(x: int) -> int:\n{branches}    return -1\n"

    warn_f = _write(tmp_path, "app/warn_fn.py", warn_body)
    err_f = _write(tmp_path, "app/err_fn.py", err_body)
    stmt_f = _write(tmp_path, "app/stmt_fn.py", many_stmts)
    comp_f = _write(tmp_path, "app/comp_fn.py", complex_fn)

    assert _rules(archcheck.check_file(warn_f, tmp_path)) == [
        (archcheck.Severity.WARN, "func-length")
    ]
    assert _rules(archcheck.check_file(err_f, tmp_path)) == [
        (archcheck.Severity.ERROR, "func-length")
    ]
    assert _rules(archcheck.check_file(stmt_f, tmp_path)) == [
        (archcheck.Severity.ERROR, "func-statements")
    ]
    assert _rules(archcheck.check_file(comp_f, tmp_path)) == [
        (archcheck.Severity.ERROR, "func-complexity")
    ]


def test_nested_function_metrics_are_isolated(tmp_path: Path) -> None:
    inner_stmts = "".join("        y = 1\n" for _ in range(25))
    outer_stmts = "".join("    x = 1\n" for _ in range(25))
    code = (
        "def outer() -> int:\n"
        "    def inner() -> int:\n"
        f"{inner_stmts}"
        "        return y\n"
        f"{outer_stmts}"
        "    return inner() + x\n"
    )
    path = _write(tmp_path, "app/nested.py", code)
    findings = archcheck.check_file(path, tmp_path)
    assert all(item.rule != "func-statements" for item in findings)


def test_identifier_word_cap_and_exemptions(tmp_path: Path) -> None:
    bad_code = """
FIVE_WORD_WARN_GLOBAL_VAL = 1
SIX_WORD_ERROR_GLOBAL_VALUE_NAME = 2

def five_word_warn_helper_fn(six_word_bad_param_name_here: int) -> int:
    six_word_bad_local_var_name = six_word_bad_param_name_here + 1
    return six_word_bad_local_var_name

def six_word_bad_function_name_here() -> int:
    ctx = 1
    return ctx
"""
    bad_path = _write(tmp_path, "app/naming_bad.py", bad_code)
    findings = archcheck.check_file(bad_path, tmp_path)
    warns = [f for f in findings if f.severity is archcheck.Severity.WARN]
    errors = [f for f in findings if f.severity is archcheck.Severity.ERROR]
    assert len(warns) == 2
    assert len(errors) == 4
    assert all(f.rule == "ident-words" for f in findings)

    exempt_code = """
from dataclasses import dataclass
from pydantic import BaseModel

class PayloadSchema(BaseModel):
    external_contract_six_word_field_name: str
    another_very_long_contract_field_name: int = 0

@dataclass(frozen=True, slots=True)
class EventRecord:
    very_long_six_word_dataclass_field: str

class AssistantServicer(BaseServicer):
    async def ExecuteTurn(self, req: object, ctx: object) -> object:
        return req

    async def CustomVeryLongSixWordRpcMethod(self, req: object, ctx: object) -> object:
        return req
"""
    exempt_path = _write(tmp_path, "app/naming_exempt.py", exempt_code)
    assert archcheck.check_file(exempt_path, tmp_path) == []

    bad_helper = """
from pydantic import BaseModel

class PayloadSchema(BaseModel):
    external_contract_six_word_field_name: str

    def six_word_bad_method_on_model(self) -> int:
        six_word_bad_local_in_model = 1
        return six_word_bad_local_in_model

class AssistantServicer(BaseServicer):
    def _helper_with_six_long_bad_words(self) -> None:
        return None
"""
    bad_helper_path = _write(tmp_path, "app/servicer_bad_helper.py", bad_helper)
    assert _rules(archcheck.check_file(bad_helper_path, tmp_path)) == [
        (archcheck.Severity.ERROR, "ident-words"),
        (archcheck.Severity.ERROR, "ident-words"),
        (archcheck.Severity.ERROR, "ident-words"),
    ]


def test_async_def_and_syntax_error_handling(tmp_path: Path) -> None:
    async_bad = _write(
        tmp_path,
        "app/async_bad.py",
        "async def six_word_bad_async_fn_name() -> int:\n    return 1\n",
    )
    syntax_bad = _write(tmp_path, "app/broken.py", "def broken(:\n    pass\n")
    assert _rules(archcheck.check_file(async_bad, tmp_path)) == [
        (archcheck.Severity.ERROR, "ident-words")
    ]
    assert _rules(archcheck.check_file(syntax_bad, tmp_path)) == [
        (archcheck.Severity.ERROR, "syntax-error")
    ]


@pytest.mark.parametrize(
    "snippet",
    [
        "import pymysql\n",
        "import aiomysql\n",
        "import mysql.connector\n",
        "import redis\n",
        "from redis.asyncio import Redis\n",
        "import sqlalchemy\n",
        "from alembic import command\n",
        "from app.database import migrations\n",
        "from app.redis_state import client\n",
        "from ..database import migrations\n",
    ],
)
def test_forbidden_stateful_imports(tmp_path: Path, snippet: str) -> None:
    path = _write(tmp_path, "app/assistant/bad_db.py", snippet)
    assert _rules(archcheck.check_file(path, tmp_path)) == [
        (archcheck.Severity.ERROR, "forbidden-import")
    ]


def test_layering_and_fake_import_boundaries(tmp_path: Path) -> None:
    harness_bad = _write(
        tmp_path,
        "app/harness/bad.py",
        "import grpc\nfrom app.assistant import svc\nfrom ..clients import tool\n",
    )
    harness_ok = _write(
        tmp_path,
        "app/harness/ok.py",
        "from app.providers import base\nfrom app.util import clock\n",
    )
    assistant_bad = _write(
        tmp_path,
        "app/assistant/bad.py",
        "import grpc\nfrom ..transport.grpc import server\n",
    )
    inference_bad = _write(
        tmp_path,
        "app/inference/bad.py",
        "from app.transport import grpc\n",
    )
    fake_init_bad = _write(
        tmp_path,
        "app/providers/__init__.py",
        "from .fake import FakeModel\n",
    )
    fake_runtime_ok = _write(
        tmp_path,
        "app/runtime.py",
        "from app.providers.fake import FakeModel\n",
    )
    fake_self_ok = _write(
        tmp_path,
        "app/providers/fake.py",
        "from app.providers import base\n",
    )

    assert len(archcheck.check_file(harness_bad, tmp_path)) == 3
    assert all(f.rule == "layer-boundary" for f in archcheck.check_file(harness_bad, tmp_path))
    assert archcheck.check_file(harness_ok, tmp_path) == []
    assert len(archcheck.check_file(assistant_bad, tmp_path)) == 2
    assert _rules(archcheck.check_file(inference_bad, tmp_path)) == [
        (archcheck.Severity.ERROR, "layer-boundary")
    ]
    assert _rules(archcheck.check_file(fake_init_bad, tmp_path)) == [
        (archcheck.Severity.ERROR, "forbidden-fake")
    ]
    assert archcheck.check_file(fake_runtime_ok, tmp_path) == []
    assert archcheck.check_file(fake_self_ok, tmp_path) == []


def test_sync_grpc_server_ban_and_aio_allowed(tmp_path: Path) -> None:
    sync_direct = _write(tmp_path, "app/transport/grpc/s1.py", "import grpc\nsrv = grpc.server()\n")
    sync_alias = _write(
        tmp_path, "app/transport/grpc/s2.py", "import grpc as g\nsrv = g.server()\n"
    )
    sync_from = _write(tmp_path, "app/transport/grpc/s3.py", "from grpc import server\n")
    aio_attr = _write(
        tmp_path, "app/transport/grpc/ok1.py", "import grpc\nsrv = grpc.aio.server()\n"
    )
    aio_from = _write(
        tmp_path, "app/transport/grpc/ok2.py", "from grpc import aio\nsrv = aio.server()\n"
    )
    aio_direct = _write(
        tmp_path, "app/transport/grpc/ok3.py", "from grpc.aio import server\nsrv = server()\n"
    )

    assert _rules(archcheck.check_file(sync_direct, tmp_path)) == [
        (archcheck.Severity.ERROR, "sync-grpc-server")
    ]
    assert _rules(archcheck.check_file(sync_alias, tmp_path)) == [
        (archcheck.Severity.ERROR, "sync-grpc-server")
    ]
    assert _rules(archcheck.check_file(sync_from, tmp_path)) == [
        (archcheck.Severity.ERROR, "sync-grpc-server")
    ]
    assert archcheck.check_file(aio_attr, tmp_path) == []
    assert archcheck.check_file(aio_from, tmp_path) == []
    assert archcheck.check_file(aio_direct, tmp_path) == []


def test_env_access_restricted_to_config_and_util_env(tmp_path: Path) -> None:
    bad_getenv = _write(tmp_path, "app/assistant/e1.py", "import os\nval = os.getenv('SECRET')\n")
    bad_environ = _write(
        tmp_path, "app/assistant/e2.py", "import os as sys_os\nval = sys_os.environ['SECRET']\n"
    )
    bad_from = _write(tmp_path, "app/assistant/e3.py", "from os import getenv, environ\n")
    ok_cpu = _write(tmp_path, "app/inference/cpu.py", "import os\ncpus = os.cpu_count()\n")
    ok_cfg = _write(
        tmp_path, "app/config/loader.py", "import os\nval = os.getenv('X') or os.environ.get('Y')\n"
    )
    ok_util = _write(tmp_path, "app/util/env.py", "import os\nval = os.environ.get('X')\n")

    assert _rules(archcheck.check_file(bad_getenv, tmp_path)) == [
        (archcheck.Severity.ERROR, "forbidden-env")
    ]
    assert _rules(archcheck.check_file(bad_environ, tmp_path)) == [
        (archcheck.Severity.ERROR, "forbidden-env")
    ]
    assert _rules(archcheck.check_file(bad_from, tmp_path)) == [
        (archcheck.Severity.ERROR, "forbidden-env"),
        (archcheck.Severity.ERROR, "forbidden-env"),
    ]
    assert archcheck.check_file(ok_cpu, tmp_path) == []
    assert archcheck.check_file(ok_cfg, tmp_path) == []
    assert archcheck.check_file(ok_util, tmp_path) == []


def test_cli_exit_codes_and_self_compliance(tmp_path: Path) -> None:
    _write(tmp_path, "app/clean.py", "def add(a: int, b: int) -> int:\n    return a + b\n")
    assert archcheck.main(["--root", str(tmp_path)]) == 0

    _write(tmp_path, "app/warn_only.py", "FIVE_WORD_WARN_ONLY_VAL = 1\n")
    assert archcheck.main(["--root", str(tmp_path)]) == 0

    _write(tmp_path, "app/fail.py", "import redis\n")
    assert archcheck.main(["--root", str(tmp_path)]) == 1

    script_path = Path(archcheck.__file__).resolve()
    assert archcheck.check_file(script_path, script_path.parent.parent) == []
