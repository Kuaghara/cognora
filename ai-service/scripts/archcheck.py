"""AST architecture and style checker for Cognora ai-service."""

from __future__ import annotations

import argparse
import ast
import re
import sys
from dataclasses import dataclass
from enum import StrEnum
from pathlib import Path

FILE_WARN_LINES = 400
FILE_ERR_LINES = 500
FUNC_WARN_LINES = 50
FUNC_ERR_LINES = 60
FUNC_MAX_STMTS = 45
FUNC_MAX_COMPLEXITY = 12
WORD_WARN_LIMIT = 5
WORD_ERR_LIMIT = 6

WORD_RE = re.compile(r"[A-Z0-9]+(?=[A-Z][a-z])|[A-Z]?[a-z][a-z0-9]*|[A-Z]+[0-9]*|[0-9]+")
FORBIDDEN_ROOTS = frozenset(
    {"MySQLdb", "aiomysql", "alembic", "hiredis", "mysql", "pymysql", "redis", "sqlalchemy"}
)
FORBIDDEN_PKGS = frozenset({"app.database", "app.redis_state"})
HARNESS_BANNED = frozenset(
    {"app.assistant", "app.clients", "app.inference", "app.transport", "grpc"}
)
BIZ_BANNED = frozenset({"app.transport", "grpc"})
SCHEMA_BASES = frozenset(
    {
        "BaseModel",
        "BaseSettings",
        "Enum",
        "IntEnum",
        "NamedTuple",
        "Protocol",
        "StrEnum",
        "TypedDict",
    }
)
PROTO_RPC_NAMES = frozenset(
    {
        "Check",
        "CorrectText",
        "ExecuteBusinessTool",
        "ExecuteTurn",
        "GenerateRecommendations",
        "InterpretReport",
        "List",
        "PhotoJudge",
        "PhotoSolve",
        "PingAssistantHarness",
        "PingBusinessTool",
        "PingInference",
        "QuickReaderChat",
        "ReciteReview",
        "RecognizeOcr",
        "TranscribeAsr",
        "TranscribeAsrStream",
        "Watch",
    }
)
ENV_ALLOWED = "app/util/env.py"
FAKE_ALLOWED = "app/runtime.py"


class Severity(StrEnum):
    """Diagnostic severity level."""

    WARN = "WARN"
    ERROR = "ERROR"


@dataclass(slots=True, frozen=True)
class Finding:
    """Single archcheck diagnostic."""

    severity: Severity
    path: str
    line: int
    rule: str
    message: str

    def format(self) -> str:
        """Render finding as a single CLI line."""
        return f"{self.severity} {self.path}:{self.line} [{self.rule}] {self.message}"


def split_words(name: str) -> list[str]:
    """Split snake_case and camelCase names with acronym grouping."""
    clean = "" if name.startswith("__") and name.endswith("__") else name.strip("_")
    return [w for part in clean.split("_") if part for w in WORD_RE.findall(part)] if clean else []


def is_exempt_file(rel: str) -> bool:
    """Return True for test or generated protobuf files."""
    path = Path(rel)
    return "tests" in path.parts or "_pb2" in path.name or "api/proto/gen/python" in rel


def _matches_prefix(target: str, prefixes: frozenset[str]) -> bool:
    return any(target == p or target.startswith(f"{p}.") for p in prefixes)


def _child_blocks(stmt: ast.stmt) -> list[list[ast.stmt]]:
    if isinstance(stmt, ast.If | ast.For | ast.AsyncFor | ast.While):
        return [stmt.body, stmt.orelse]
    if isinstance(stmt, ast.With | ast.AsyncWith):
        return [stmt.body]
    if isinstance(stmt, ast.Try | ast.TryStar):
        return [stmt.body, *[h.body for h in stmt.handlers], stmt.orelse, stmt.finalbody]
    return [case.body for case in stmt.cases] if isinstance(stmt, ast.Match) else []


def count_statements(func: ast.FunctionDef | ast.AsyncFunctionDef) -> int:
    """Count statements inside a function, excluding nested defs and docstring."""
    body = list(func.body)
    first = body[0] if body else None
    if (
        isinstance(first, ast.Expr)
        and isinstance(first.value, ast.Constant)
        and isinstance(first.value.value, str)
    ):
        body = body[1:]
    total, stack = 0, [body]
    while stack:
        for stmt in stack.pop():
            total += 1
            if not isinstance(stmt, ast.FunctionDef | ast.AsyncFunctionDef | ast.ClassDef):
                stack.extend(_child_blocks(stmt))
    return total


def calc_complexity(func: ast.FunctionDef | ast.AsyncFunctionDef) -> int:
    """Compute McCabe cyclomatic complexity matching Ruff C901."""
    score = 1
    stack: list[ast.AST] = list(reversed(func.body))
    while stack:
        node = stack.pop()
        if isinstance(node, ast.If | ast.ExceptHandler):
            score += 1
        elif isinstance(node, ast.For | ast.AsyncFor | ast.While):
            score += 2 if node.orelse else 1
        elif isinstance(node, ast.Try | ast.TryStar):
            score += 1 if node.orelse else 0
        elif isinstance(node, ast.match_case):
            is_wild = isinstance(node.pattern, ast.MatchAs) and node.pattern.pattern is None
            score += 0 if is_wild and node.guard is None else 1
        if not isinstance(node, ast.FunctionDef | ast.AsyncFunctionDef | ast.ClassDef):
            stack.extend(reversed(list(ast.iter_child_nodes(node))))
    return score


def _expr_name(expr: ast.expr) -> str:
    if isinstance(expr, ast.Name):
        return expr.id
    return expr.attr if isinstance(expr, ast.Attribute) else ""


def _extract_names(target: ast.AST) -> list[tuple[str, int]]:
    if isinstance(target, ast.Name):
        return [(target.id, target.lineno)]
    if isinstance(target, ast.Tuple | ast.List):
        return [pair for elt in target.elts for pair in _extract_names(elt)]
    return _extract_names(target.value) if isinstance(target, ast.Starred) else []


def _node_bindings(node: ast.AST) -> list[tuple[str, int]]:
    if isinstance(node, ast.Assign):
        return [pair for t in node.targets for pair in _extract_names(t)]
    if isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name):
        return [(node.target.id, node.target.lineno)]
    if isinstance(node, ast.For | ast.AsyncFor | ast.comprehension):
        return _extract_names(node.target)
    if isinstance(node, ast.withitem) and node.optional_vars is not None:
        return _extract_names(node.optional_vars)
    if isinstance(node, ast.NamedExpr):
        return [(node.target.id, node.target.lineno)]
    if isinstance(node, ast.ExceptHandler | ast.MatchAs | ast.MatchStar) and node.name:
        return [(node.name, node.lineno)]
    return [(node.rest, node.lineno)] if isinstance(node, ast.MatchMapping) and node.rest else []


class _FileChecker:
    """AST checker bound to a single source file."""

    def __init__(self, rel: str) -> None:
        self.rel = rel
        self.out: list[Finding] = []
        path = Path(rel)
        self.env_ok = rel == ENV_ALLOWED or rel.startswith("app/config/")
        self.fake_ok = rel == FAKE_ALLOWED or bool({"fake", "fakes"} & {path.stem, *path.parts})

    def _err(self, line: int, rule: str, msg: str) -> None:
        self.out.append(Finding(Severity.ERROR, self.rel, line, rule, msg))

    def _warn(self, line: int, rule: str, msg: str) -> None:
        self.out.append(Finding(Severity.WARN, self.rel, line, rule, msg))

    def run(self, text: str) -> list[Finding]:
        """Validate line count, imports, attributes, metrics, and names."""
        lines = len(text.splitlines())
        if lines > FILE_ERR_LINES:
            self._err(lines, "file-length", f"file has {lines} lines (max {FILE_ERR_LINES})")
        elif lines >= FILE_WARN_LINES:
            self._warn(lines, "file-length", f"file has {lines} lines (< {FILE_WARN_LINES})")
        try:
            tree = ast.parse(text, filename=self.rel)
        except SyntaxError as exc:
            self._err(exc.lineno or 1, "syntax-error", exc.msg)
            return self.out
        grpc_aliases, os_aliases = self._check_imports(tree)
        self._check_attrs(tree, grpc_aliases, os_aliases)
        self._walk_stmts(tree.body, set(), "global")
        return self.out

    def _check_target(self, line: int, target: str) -> bool:
        before = len(self.out)
        root = target.split(".", 1)[0]
        if root in FORBIDDEN_ROOTS or _matches_prefix(target, FORBIDDEN_PKGS):
            self._err(line, "forbidden-import", f"forbidden import '{target}'")
            return True
        if self.rel.startswith("app/harness/") and _matches_prefix(target, HARNESS_BANNED):
            self._err(line, "layer-boundary", f"app/harness cannot import '{target}'")
        elif self.rel.startswith(("app/assistant/", "app/inference/")) and _matches_prefix(
            target, BIZ_BANNED
        ):
            self._err(line, "layer-boundary", f"business layer cannot import '{target}'")
        if not self.fake_ok and {"fake", "fakes"} & set(target.split(".")):
            self._err(line, "forbidden-fake", f"production code cannot import '{target}'")
        return len(self.out) > before

    def _resolve_base(self, node: ast.ImportFrom) -> str:
        if node.level == 0:
            return node.module or ""
        pkg = list(Path(self.rel).with_suffix("").parts)[:-1]
        drop = node.level - 1
        prefix = pkg[: len(pkg) - drop] if drop <= len(pkg) else []
        return ".".join([*prefix, node.module] if node.module else prefix)

    def _check_imports(self, tree: ast.Module) -> tuple[set[str], set[str]]:
        grpc_aliases: set[str] = set()
        os_aliases: set[str] = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    self._check_target(node.lineno, alias.name)
                    root = alias.name.split(".", 1)[0]
                    if alias.name == "grpc" or (alias.asname is None and root == "grpc"):
                        grpc_aliases.add(alias.asname or "grpc")
                    if alias.name == "os" or (alias.asname is None and root == "os"):
                        os_aliases.add(alias.asname or "os")
            elif isinstance(node, ast.ImportFrom):
                self._visit_import_from(node)
        return grpc_aliases, os_aliases

    def _visit_import_from(self, node: ast.ImportFrom) -> None:
        base = self._resolve_base(node)
        if not (bool(base) and self._check_target(node.lineno, base)):
            for alias in node.names:
                if alias.name != "*":
                    target = f"{base}.{alias.name}" if base else alias.name
                    self._check_target(node.lineno, target)
        if base == "grpc" and any(a.name == "server" for a in node.names):
            self._err(node.lineno, "sync-grpc-server", "sync grpc.server is forbidden")
        if base == "os" and not self.env_ok:
            for alias in node.names:
                if alias.name in {"getenv", "environ"}:
                    self._err(node.lineno, "forbidden-env", f"os.{alias.name} is forbidden here")

    def _check_attrs(self, tree: ast.Module, grpc_aliases: set[str], os_aliases: set[str]) -> None:
        for node in ast.walk(tree):
            if not isinstance(node, ast.Attribute) or not isinstance(node.value, ast.Name):
                continue
            owner = node.value.id
            if owner in grpc_aliases and node.attr == "server":
                self._err(node.lineno, "sync-grpc-server", "sync grpc.server is forbidden")
            if not self.env_ok and owner in os_aliases and node.attr in {"getenv", "environ"}:
                self._err(node.lineno, "forbidden-env", f"os.{node.attr} is forbidden here")

    def _check_ident(self, name: str, line: int, kind: str) -> None:
        count = len(split_words(name))
        if count >= WORD_ERR_LIMIT:
            self._err(line, "ident-words", f"{kind} '{name}' has {count} words (max 4)")
        elif count == WORD_WARN_LIMIT:
            self._warn(line, "ident-words", f"{kind} '{name}' has {count} words (<= 4)")

    def _check_metrics(self, func: ast.FunctionDef | ast.AsyncFunctionDef) -> None:
        lines = (func.end_lineno or func.lineno) - func.lineno + 1
        if lines > FUNC_ERR_LINES:
            self._err(func.lineno, "func-length", f"'{func.name}' has {lines} lines")
        elif lines > FUNC_WARN_LINES:
            self._warn(func.lineno, "func-length", f"'{func.name}' has {lines} lines")
        stmts = count_statements(func)
        if stmts > FUNC_MAX_STMTS:
            self._err(func.lineno, "func-statements", f"'{func.name}' has {stmts} statements")
        score = calc_complexity(func)
        if score > FUNC_MAX_COMPLEXITY:
            self._err(func.lineno, "func-complexity", f"'{func.name}' complexity is {score}")

    def _record_bindings(self, node: ast.AST, kind: str, seen: set[str]) -> None:
        for name, line in _node_bindings(node):
            if name not in seen:
                seen.add(name)
                self._check_ident(name, line, kind)

    def _check_func(self, func: ast.FunctionDef | ast.AsyncFunctionDef, in_servicer: bool) -> None:
        self._check_metrics(func)
        if func.name not in PROTO_RPC_NAMES and not (in_servicer and func.name[:1].isupper()):
            self._check_ident(func.name, func.lineno, "function")
        seen: set[str] = set()
        args = func.args
        for arg in (*args.posonlyargs, *args.args, *args.kwonlyargs, args.vararg, args.kwarg):
            if arg is not None and arg.arg not in {"self", "cls"} and arg.arg not in seen:
                seen.add(arg.arg)
                self._check_ident(arg.arg, arg.lineno, "parameter")
        stack: list[ast.AST] = list(reversed(func.body))
        while stack:
            node = stack.pop()
            if isinstance(node, ast.FunctionDef | ast.AsyncFunctionDef):
                self._check_func(node, False)
            elif isinstance(node, ast.ClassDef):
                self._check_class(node)
            else:
                self._record_bindings(node, "local", seen)
                stack.extend(reversed(list(ast.iter_child_nodes(node))))

    def _check_class(self, cls: ast.ClassDef) -> None:
        servicer = any(_expr_name(base).endswith("Servicer") for base in cls.bases)
        schema = any(_expr_name(base) in SCHEMA_BASES for base in cls.bases) or any(
            _expr_name(d.func if isinstance(d, ast.Call) else d) == "dataclass"
            for d in cls.decorator_list
        )
        self._walk_stmts(cls.body, set(), "attribute", (servicer, schema))

    def _walk_stmts(
        self,
        stmts: list[ast.stmt],
        seen: set[str],
        kind: str,
        flags: tuple[bool, bool] = (False, False),
    ) -> None:
        rpc, skip = flags
        for stmt in stmts:
            if isinstance(stmt, ast.FunctionDef | ast.AsyncFunctionDef):
                self._check_func(stmt, rpc)
            elif isinstance(stmt, ast.ClassDef):
                self._check_class(stmt)
            elif not skip:
                self._record_bindings(stmt, kind, seen)
                if kind == "global":
                    for block in _child_blocks(stmt):
                        self._walk_stmts(block, seen, kind)


def check_file(path: Path, root: Path) -> list[Finding]:
    """Run all architecture and style checks on a single Python file."""
    rel = path.relative_to(root).as_posix()
    return [] if is_exempt_file(rel) else _FileChecker(rel).run(path.read_text(encoding="utf-8"))


def check_tree(root: Path) -> tuple[list[Finding], int]:
    """Check all Python files under root/app and return findings plus file count."""
    app_dir = root / "app"
    if not app_dir.exists():
        return [], 0
    paths = [
        p
        for p in sorted(app_dir.rglob("*.py"))
        if not is_exempt_file(p.relative_to(root).as_posix())
    ]
    findings = sorted(
        (f for p in paths for f in check_file(p, root)), key=lambda f: (f.path, f.line, f.rule)
    )
    return findings, len(paths)


def main(argv: list[str] | None = None) -> int:
    """CLI entrypoint for Cognora ai-service archcheck."""
    parser = argparse.ArgumentParser(description="Check Cognora ai-service architecture rules.")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    args = parser.parse_args(argv)
    findings, checked = check_tree(args.root.resolve())
    for item in findings:
        sys.stdout.write(f"{item.format()}\n")
    errors = sum(1 for item in findings if item.severity is Severity.ERROR)
    warns = sum(1 for item in findings if item.severity is Severity.WARN)
    if errors == 0:
        sys.stdout.write(f"archcheck: OK ({checked} files checked, {warns} warnings, 0 errors)\n")
        return 0
    sys.stderr.write(f"archcheck: FAILED ({errors} errors, {warns} warnings)\n")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
