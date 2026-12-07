"""Explicit, fenced Run state machine for the Assistant Harness."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime
from types import MappingProxyType
from uuid import uuid4

from app.assistant.errors import (
    InvalidRunTransitionError,
    LeaseGenerationConflictError,
    RunNotExpiredError,
    StateVersionConflictError,
    TerminalRunError,
)
from app.assistant.models import (
    TERMINAL_RUN_STATUSES,
    WAITING_RUN_STATUSES,
    ActorType,
    RunRecord,
    RunStatus,
    RunTransition,
    WaitingKind,
)

TRANSITION_MATRIX = MappingProxyType(
    {
        RunStatus.RUNNING: frozenset(
            {
                RunStatus.WAITING_INPUT,
                RunStatus.WAITING_APPROVAL,
                RunStatus.INTERRUPTED,
                RunStatus.COMPLETED,
                RunStatus.CANCELLED,
                RunStatus.FAILED,
            }
        ),
        RunStatus.WAITING_INPUT: frozenset({RunStatus.RUNNING, RunStatus.EXPIRED}),
        RunStatus.WAITING_APPROVAL: frozenset({RunStatus.RUNNING, RunStatus.EXPIRED}),
        RunStatus.INTERRUPTED: frozenset({RunStatus.RECOVERING}),
        RunStatus.RECOVERING: frozenset({RunStatus.RUNNING, RunStatus.FAILED}),
        RunStatus.COMPLETED: frozenset(),
        RunStatus.CANCELLED: frozenset(),
        RunStatus.FAILED: frozenset(),
        RunStatus.EXPIRED: frozenset(),
    }
)


@dataclass(frozen=True, slots=True)
class StateTransitionResult:
    run: RunRecord
    transition: RunTransition


class RunStateMachine:
    """Pure domain transition logic; persistence is an injected boundary."""

    def transition(
        self,
        run: RunRecord,
        target: RunStatus,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        event_type: str,
        actor_type: ActorType = ActorType.SYSTEM,
        actor_id: str | None = None,
        reason_code: str | None = None,
        now: datetime | None = None,
        waiting_kind: WaitingKind | None = None,
        waiting_deadline: datetime | None = None,
        lease_id: str | None = None,
        rotate_lease_generation: bool = False,
        terminal_code: str | None = None,
    ) -> StateTransitionResult:
        self._assert_fencing(run, expected_state_version, expected_lease_generation)
        if run.status in TERMINAL_RUN_STATUSES:
            raise TerminalRunError(f"run {run.run_id} is already terminal")
        if target not in TRANSITION_MATRIX[run.status]:
            raise InvalidRunTransitionError(
                f"run {run.run_id} cannot transition from {run.status} to {target}"
            )
        if target in WAITING_RUN_STATUSES:
            if waiting_kind is None or waiting_deadline is None:
                raise InvalidRunTransitionError(
                    "waiting transitions require waiting_kind and waiting_deadline"
                )
        elif waiting_kind is not None or waiting_deadline is not None:
            raise InvalidRunTransitionError(
                "waiting metadata is only valid for waiting transitions"
            )

        timestamp = now or datetime.now(UTC)
        next_generation = (
            run.lease_generation + 1 if rotate_lease_generation else run.lease_generation
        )
        next_state_version = run.state_version + 1
        resume_count = run.resume_count
        if run.status in WAITING_RUN_STATUSES | {RunStatus.INTERRUPTED} and target in {
            RunStatus.RUNNING,
            RunStatus.RECOVERING,
        }:
            resume_count += 1

        updated = run.model_copy(
            update={
                "status": target,
                "state_version": next_state_version,
                "lease_generation": next_generation,
                "lease_id": lease_id if target is RunStatus.RUNNING else None,
                "waiting_kind": waiting_kind if target in WAITING_RUN_STATUSES else None,
                "waiting_since": timestamp if target in WAITING_RUN_STATUSES else None,
                "waiting_deadline": (waiting_deadline if target in WAITING_RUN_STATUSES else None),
                "resume_count": resume_count,
                "terminal_code": terminal_code if target in TERMINAL_RUN_STATUSES else None,
                "updated_at": timestamp,
                "finished_at": timestamp if target in TERMINAL_RUN_STATUSES else None,
            }
        )
        transition = RunTransition(
            transition_id=f"tr_{uuid4().hex}",
            run_id=run.run_id,
            from_status=run.status,
            to_status=target,
            event_type=event_type,
            actor_type=actor_type,
            actor_id=actor_id,
            lease_generation=next_generation,
            reason_code=reason_code,
            created_at=timestamp,
        )
        return StateTransitionResult(run=updated, transition=transition)

    def rotate_lease(
        self,
        run: RunRecord,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        lease_id: str,
        event_type: str = "LEASE_ROTATED",
        actor_type: ActorType = ActorType.SERVICE,
        actor_id: str | None = None,
        reason_code: str | None = None,
        now: datetime | None = None,
    ) -> StateTransitionResult:
        """Rotate a waiting lease without changing the public Run status."""

        self._assert_fencing(run, expected_state_version, expected_lease_generation)
        if run.status in TERMINAL_RUN_STATUSES:
            raise TerminalRunError(f"run {run.run_id} is already terminal")
        if run.status not in WAITING_RUN_STATUSES | {RunStatus.INTERRUPTED}:
            raise InvalidRunTransitionError(
                f"run {run.run_id} is not waiting and cannot rotate a resume lease"
            )
        timestamp = now or datetime.now(UTC)
        updated = run.model_copy(
            update={
                "state_version": run.state_version + 1,
                "lease_generation": run.lease_generation + 1,
                "lease_id": lease_id,
                "updated_at": timestamp,
            }
        )
        transition = RunTransition(
            transition_id=f"tr_{uuid4().hex}",
            run_id=run.run_id,
            from_status=run.status,
            to_status=run.status,
            event_type=event_type,
            actor_type=actor_type,
            actor_id=actor_id,
            lease_generation=updated.lease_generation,
            reason_code=reason_code,
            created_at=timestamp,
        )
        return StateTransitionResult(run=updated, transition=transition)

    def expire(
        self,
        run: RunRecord,
        *,
        expected_state_version: int,
        expected_lease_generation: int,
        now: datetime,
        event_type: str = "WAITING_TIMEOUT",
    ) -> StateTransitionResult:
        if run.status not in WAITING_RUN_STATUSES:
            raise InvalidRunTransitionError("only waiting runs can expire")
        if run.waiting_deadline is None or run.waiting_deadline > now:
            raise RunNotExpiredError(f"run {run.run_id} is not yet expired")
        return self.transition(
            run,
            RunStatus.EXPIRED,
            expected_state_version=expected_state_version,
            expected_lease_generation=expected_lease_generation,
            event_type=event_type,
            actor_type=ActorType.SYSTEM,
            reason_code="WAITING_TIMEOUT",
            now=now,
            terminal_code="WAITING_TIMEOUT",
        )

    @staticmethod
    def _assert_fencing(
        run: RunRecord,
        expected_state_version: int,
        expected_lease_generation: int,
    ) -> None:
        if run.state_version != expected_state_version:
            raise StateVersionConflictError(expected_state_version, run.state_version)
        if run.lease_generation != expected_lease_generation:
            raise LeaseGenerationConflictError(
                expected_lease_generation,
                run.lease_generation,
            )
