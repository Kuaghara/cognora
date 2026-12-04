package assistant_test

import (
	"context"
	"encoding/json"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

type sqlTxPlanApprover struct {
	db        *database.DB
	failWrite bool
}

func (p *sqlTxPlanApprover) CreateApprovedPlan(
	ctx context.Context,
	_ string,
	in assistant.ApprovedPlanInput,
) (assistant.ApprovedPlanResult, error) {
	if _, err := p.db.Conn(ctx).ExecContext(ctx, "INSERT INTO study_plans (title) VALUES (?)", in.Title); err != nil {
		return assistant.ApprovedPlanResult{}, err
	}
	if p.failWrite {
		return assistant.ApprovedPlanResult{}, errors.New("plan task insert failed")
	}
	return assistant.ApprovedPlanResult{
		PlanPublicID: "pln-tx-1",
		Title:        in.Title,
		StartDate:    in.StartDate.Format("2006-01-02"),
		EndDate:      in.EndDate.Format("2006-01-02"),
		TaskCount:    len(in.Tasks),
	}, nil
}

func (p *sqlTxPlanApprover) DeleteApprovedPlan(ctx context.Context, _, planID string) error {
	_, err := p.db.Conn(ctx).ExecContext(ctx, "UPDATE study_plans SET is_deleted = 1 WHERE public_id = ?", planID)
	return err
}

func (p *sqlTxPlanApprover) PreviewDeletePlan(_ context.Context, _, planID string) (assistant.PlanDeleteInfo, error) {
	return assistant.PlanDeleteInfo{PlanPublicID: planID, Title: "t"}, nil
}

func mockApprovalLockQueries(mock sqlmock.Sqlmock, now time.Time, argsJSON, hash string) {
	convCols := []string{
		"id", "user_id", "space_id", "title", "lifecycle_status", "active_run_id",
		"last_run_id", "last_message_at", "summary_text", "last_summarized_message_id",
		"summary_version", "summary_updated_at", "created_at", "updated_at",
	}
	runCols := []string{
		"id", "conversation_id", "user_id", "origin_request_id", "last_request_id",
		"client_message_id", "status", "state_version", "checkpoint_json",
		"waiting_kind", "waiting_since", "waiting_deadline", "resume_count",
		"terminal_code", "model", "input_tokens", "output_tokens", "cache_hit_tokens",
		"first_token_ms", "total_ms", "error_code", "created_at", "updated_at", "finished_at",
	}
	pendCols := []string{
		"run_id", "sequence_no", "user_id", "space_id", "tool_name",
		"arguments_json", "payload_hash", "preview_json", "status",
		"created_at", "expires_at", "decided_at",
	}
	exp := now.Add(15 * time.Minute)
	mock.ExpectBegin()
	mock.ExpectQuery("FROM assistant_conversations.*FOR UPDATE").
		WillReturnRows(sqlmock.NewRows(convCols).AddRow(
			"conv-1", uint64(1), uint64(10), "学习", "ACTIVE", "run-1", "run-1",
			now, "", nil, uint64(0), nil, now, now,
		))
	mock.ExpectQuery("FROM assistant_runs.*FOR UPDATE").
		WillReturnRows(sqlmock.NewRows(runCols).AddRow(
			"run-1", "conv-1", uint64(1), "req-0", "req-0", "cm-1",
			"WAITING_APPROVAL", uint64(2), nil, "APPROVAL", now, exp, uint32(0),
			"", "", nil, nil, nil, nil, nil, "", now, now, nil,
		))
	mock.ExpectQuery("FROM assistant_pending_actions.*FOR UPDATE").
		WillReturnRows(sqlmock.NewRows(pendCols).AddRow(
			"run-1", uint32(1), uint64(1), uint64(10), "plan_generate",
			[]byte(argsJSON), hash, []byte(`{"title":"数学"}`), "PENDING",
			now, exp, nil,
		))
}

func TestMySQLRepoSingleTxApprovalRollbackOnPlanFailure(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	spaces := &stubSpaceLoader{byActor: map[string]assistant.SpaceInfo{
		"usr-1": {UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10"},
	}}
	svc := assistant.NewService(assistant.Deps{
		DB:     db,
		Repo:   assistant.NewMySQLRepo(db),
		Spaces: spaces,
		Plans:  &sqlTxPlanApprover{db: db, failWrite: true},
		AI:     aifake.New(),
		Clock:  clk,
	})

	argsJSON := `{"dateRange":3,"goal":"数学"}`
	hash := cognorautil.SHA256Hex(argsJSON)
	mockApprovalLockQueries(mock, now, argsJSON, hash)
	// Plan write joins the EXACT same SQL transaction; failure triggers ROLLBACK (zero COMMIT).
	mock.ExpectExec("INSERT INTO study_plans").WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectRollback()

	_, err = svc.ResolveApproval(context.Background(), "usr-1", "conv-1", "run-1", assistant.ApproveInput{
		Decision:   assistant.ActionApprove,
		SequenceNo: 1,
		RequestID:  "req-app-rb",
	})
	if err == nil {
		t.Fatalf("expected rollback error when PlanApprover fails")
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet sqlmock expectations: %v", err)
	}
}

func TestMySQLRepoSingleTxApprovalCommitAtomicity(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	spaces := &stubSpaceLoader{byActor: map[string]assistant.SpaceInfo{
		"usr-1": {UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10"},
	}}
	aiStub := &turnAIStub{Fake: aifake.New()}
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"计划已创建","model":"deepseek-flash"}`})
		return nil
	})
	svc := assistant.NewService(assistant.Deps{
		DB:     db,
		Repo:   assistant.NewMySQLRepo(db),
		Spaces: spaces,
		Plans:  &sqlTxPlanApprover{db: db, failWrite: false},
		AI:     aiStub,
		Clock:  clk,
	})

	argsJSON := `{"dateRange":3,"goal":"数学"}`
	hash := cognorautil.SHA256Hex(argsJSON)
	mockApprovalLockQueries(mock, now, argsJSON, hash)
	mock.ExpectExec("INSERT INTO study_plans").WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectExec("UPDATE assistant_pending_actions").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE assistant_runs").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO assistant_run_turns").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO assistant_run_transitions").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	// Post-commit context load + APPROVAL_SUMMARY final DB commit.
	mock.ExpectQuery("FROM assistant_messages").WillReturnRows(sqlmock.NewRows([]string{
		"id", "conversation_id", "user_id", "role", "content", "content_json", "run_id", "created_at",
	}))
	mock.ExpectBegin()
	mock.ExpectExec("INSERT INTO assistant_messages").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE assistant_runs").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE assistant_run_turns").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE assistant_conversations").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO assistant_run_transitions").WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	h, err := svc.ResolveApproval(context.Background(), "usr-1", "conv-1", "run-1", assistant.ApproveInput{
		Decision:   assistant.ActionApprove,
		SequenceNo: 1,
		RequestID:  "req-app-ok",
	})
	if err != nil {
		t.Fatalf("ResolveApproval(commit) error = %v", err)
	}
	var evs []assistant.StreamEvent
	if err := h.Stream(context.Background(), func(ev assistant.StreamEvent) error {
		evs = append(evs, ev)
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	if len(evs) == 0 || evs[len(evs)-1].Event != "done" {
		t.Fatalf("expected done after APPROVAL_SUMMARY, got %+v", evs)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet sqlmock expectations: %v", err)
	}
}

func TestMySQLRepo7TableHardDeleteInSingleTx(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	spaces := &stubSpaceLoader{byActor: map[string]assistant.SpaceInfo{
		"usr-1": {UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10"},
	}}
	svc := assistant.NewService(assistant.Deps{
		DB:     db,
		Repo:   assistant.NewMySQLRepo(db),
		Spaces: spaces,
	})

	convCols := []string{
		"id", "user_id", "space_id", "title", "lifecycle_status", "active_run_id",
		"last_run_id", "last_message_at", "summary_text", "last_summarized_message_id",
		"summary_version", "summary_updated_at", "created_at", "updated_at",
	}
	mock.ExpectQuery("FROM assistant_conversations").
		WillReturnRows(sqlmock.NewRows(convCols).AddRow(
			"conv-del", uint64(1), uint64(10), "删", "ACTIVE", nil, nil,
			now, "", nil, uint64(0), nil, now, now,
		))
	mock.ExpectBegin()
	mock.ExpectQuery("FROM assistant_conversations.*FOR UPDATE").
		WillReturnRows(sqlmock.NewRows(convCols).AddRow(
			"conv-del", uint64(1), uint64(10), "删", "ACTIVE", nil, nil,
			now, "", nil, uint64(0), nil, now, now,
		))
	mock.ExpectQuery("FROM assistant_conversations.*FOR UPDATE").
		WillReturnRows(sqlmock.NewRows(convCols).AddRow(
			"conv-del", uint64(1), uint64(10), "删", "ACTIVE", nil, nil,
			now, "", nil, uint64(0), nil, now, now,
		))
	for _, tbl := range []string{
		"DELETE FROM assistant_memory",
		"DELETE pa FROM assistant_pending_actions",
		"DELETE ti FROM assistant_tool_invocations",
		"DELETE tr FROM assistant_run_transitions",
		"DELETE rt FROM assistant_run_turns",
		"DELETE FROM assistant_messages",
		"DELETE FROM assistant_runs",
		"DELETE FROM assistant_conversations",
	} {
		mock.ExpectExec(tbl).WillReturnResult(sqlmock.NewResult(0, 1))
	}
	mock.ExpectCommit()

	if err := svc.DeleteConversation(context.Background(), "usr-1", "conv-del"); err != nil {
		t.Fatalf("DeleteConversation(sqlmock) error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet sqlmock expectations: %v", err)
	}
	_ = json.RawMessage(nil)
}
