package space_test

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/space/spacefake"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
)

func setupSpaceService(t *testing.T) (
	*space.Service,
	*spacefake.Repo,
	*redisfake.Fake,
	user.User,
	user.User,
) {
	t.Helper()
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	uRepo := userfake.New()
	u1, err := uRepo.Create(context.Background(), user.User{PublicID: "usr-1", Username: "u1"})
	if err != nil {
		t.Fatal(err)
	}
	u2, err := uRepo.Create(context.Background(), user.User{PublicID: "usr-2", Username: "u2"})
	if err != nil {
		t.Fatal(err)
	}
	spRepo := spacefake.New()
	rCache := redisfake.New(clk)
	svc := space.NewService(space.Deps{
		Repo:  spRepo,
		Users: uRepo,
		Cache: rCache,
		Clock: clk,
	})
	return svc, spRepo, rCache, u1, u2
}

func TestSpaceActivationCacheInvalidationAndIsolation(t *testing.T) {
	svc, _, rCache, u1, u2 := setupSpaceService(t)
	ctx := context.Background()

	if _, err := svc.Current(ctx, u1.PublicID); !errors.Is(err, space.ErrNoActive) {
		t.Fatalf("expected ErrNoActive (4091), got %v", err)
	}

	target := time.Date(2027, 6, 1, 0, 0, 0, 0, time.UTC)
	sp1, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{
		TemplateType: "考研",
		Goal:         "上岸",
		TargetDate:   &target,
	})
	if err != nil || !sp1.IsActive || sp1.Name != "考研空间" {
		t.Fatalf("CreateAndActivate(sp1) = (%+v, %v)", sp1, err)
	}

	// Populate 20m Redis hot cache.
	cached, err := svc.GetCurrentCached(ctx, u1.PublicID)
	if err != nil || cached.SpacePublicID != sp1.PublicID || cached.TargetDate != "2027-06-01" {
		t.Fatalf("GetCurrentCached() = (%+v, %v)", cached, err)
	}
	if _, hit, _ := rCache.GetUserSpace(ctx, u1.PublicID); !hit {
		t.Fatalf("expected user_space Redis cache to be populated")
	}

	// Persona update must invalidate Redis hot cache.
	if _, err := svc.UpdatePersona(ctx, u1.PublicID, sp1.PublicID, space.PersonaInput{
		AssistantName: "线性代数教练",
		Bio:           "严谨",
	}); err != nil {
		t.Fatal(err)
	}
	if _, hit, _ := rCache.GetUserSpace(ctx, u1.PublicID); hit {
		t.Fatalf("expected persona update to invalidate Redis user_space cache")
	}
	cached2, err := svc.GetCurrentCached(ctx, u1.PublicID)
	if err != nil || cached2.AssistantName != "线性代数教练" {
		t.Fatalf("reloaded cache = (%+v, %v)", cached2, err)
	}

	// Creating second space deactivates sp1 and invalidates cache.
	sp2, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{
		Name: "英语四级冲刺",
	})
	if err != nil || sp2.TemplateType != "四六级" {
		t.Fatalf("CreateAndActivate(sp2) = (%+v, %v)", sp2, err)
	}
	if _, hit, _ := rCache.GetUserSpace(ctx, u1.PublicID); hit {
		t.Fatalf("expected space switch to invalidate Redis user_space cache")
	}

	// Cross-user access must return 4040.
	if _, err := svc.Activate(ctx, u2.PublicID, sp1.PublicID); !errors.Is(err, space.ErrNotFound) {
		t.Fatalf("cross-user Activate error = %v, want 4040", err)
	}

	// Clear countdown via UpdateTargetDate(nil) and SoftDelete.
	cleared, err := svc.UpdateTargetDate(ctx, u1.PublicID, sp1.PublicID, nil)
	if err != nil || cleared.TargetDate != nil {
		t.Fatalf("UpdateTargetDate(nil) = (%+v, %v)", cleared, err)
	}
	if err := svc.SoftDelete(ctx, u1.PublicID, sp2.PublicID); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.Current(ctx, u1.PublicID); !errors.Is(err, space.ErrNoActive) {
		t.Fatalf("expected ErrNoActive after deleting active space, got %v", err)
	}
}

func TestWorkspaceFeaturesFeatureDataAndCuratedFallback(t *testing.T) {
	svc, spRepo, _, u1, _ := setupSpaceService(t)
	ctx := context.Background()

	sp1, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{TemplateType: "考研"})
	if err != nil {
		t.Fatal(err)
	}
	sp2, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{TemplateType: "考研", Name: "考研二战"})
	if err != nil {
		t.Fatal(err)
	}
	spRepo.SeedCurated(sp1.ID, []space.CuratedItem{{ID: "1", Category: "math", Title: "高数真题"}})

	// Workspace aliases & dedup.
	ws, err := svc.UpdateWorkspaceConfig(ctx, u1.PublicID, sp1.PublicID, []string{
		"voice_recognition",
		"more_placeholder",
		"wrongbook_quick",
	})
	if err != nil || len(ws.SecondaryFeatures) != 2 || ws.SecondaryFeatures[0] != "wrongbook_quick" {
		t.Fatalf("UpdateWorkspaceConfig() = (%+v, %v)", ws, err)
	}

	// >24 features rejected.
	tooMany := make([]string, 25)
	for i := range tooMany {
		tooMany[i] = "photo_solve"
	}
	if _, err := svc.UpdateWorkspaceConfig(ctx, u1.PublicID, sp1.PublicID, tooMany); err == nil {
		t.Fatalf("expected error for >24 secondary features")
	}

	// Feature data CRUD.
	_, fdErr := svc.PutFeatureData(
		ctx,
		u1.PublicID,
		sp1.PublicID,
		"more_placeholder",
		json.RawMessage(`{"k":1}`),
	)
	if fdErr != nil {
		t.Fatalf("PutFeatureData() error = %v", fdErr)
	}
	gotFD, err := svc.GetFeatureData(ctx, u1.PublicID, sp1.PublicID, "common_resource_list")
	if err != nil || string(gotFD.Payload) != `{"k":1}` {
		t.Fatalf("GetFeatureData() = (%+v, %v)", gotFD, err)
	}
	if err := svc.DeleteFeatureData(ctx, u1.PublicID, sp1.PublicID, "common_resource_list"); err != nil {
		t.Fatal(err)
	}

	// Non-custom space falls back to same-user same-template curated content.
	curated, err := svc.ListCuratedContent(ctx, u1.PublicID, sp2.PublicID)
	if err != nil || len(curated) != 1 || curated[0].Title != "高数真题" {
		t.Fatalf("ListCuratedContent(fallback) = (%+v, %v)", curated, err)
	}
}

func TestMySQLRepoActivateSingleTx(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	uRepo := userfake.New()
	u1, err := uRepo.Create(context.Background(), user.User{PublicID: "usr-1", Username: "u1"})
	if err != nil {
		t.Fatal(err)
	}
	rCache := redisfake.New(clk)
	_ = rCache.SetUserSpace(context.Background(), u1.PublicID, redis.UserSpaceCache{SpacePublicID: "old"})

	svc := space.NewService(space.Deps{
		DB:    db,
		Repo:  space.NewMySQLRepo(db),
		Users: uRepo,
		Cache: rCache,
		Clock: clk,
	})

	cols := []string{
		"id", "public_id", "user_id", "name", "template_type",
		"goal", "target_date", "description", "is_active", "is_deleted",
		"created_at", "updated_at",
	}
	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id, public_id, user_id.*FROM learning_spaces.*FOR UPDATE").
		WithArgs(u1.ID, "sp-2").
		WillReturnRows(sqlmock.NewRows(cols).AddRow(
			uint64(2), "sp-2", u1.ID, "考研空间", "考研",
			"上岸", nil, "", false, false, now, now,
		))
	mock.ExpectExec("UPDATE learning_spaces\\s+SET is_active = 0").
		WithArgs(now, u1.ID).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE learning_spaces\\s+SET is_active = 1").
		WithArgs(now, uint64(2), u1.ID).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	activated, err := svc.Activate(context.Background(), u1.PublicID, "sp-2")
	if err != nil || !activated.IsActive || activated.PublicID != "sp-2" {
		t.Fatalf("Activate(sqlmock) = (%+v, %v)", activated, err)
	}
	if _, hit, _ := rCache.GetUserSpace(context.Background(), u1.PublicID); hit {
		t.Fatalf("expected Activate to invalidate Redis user_space cache")
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}

func TestSpaceConcurrentConflictAndLengthCaps(t *testing.T) {
	svc, spRepo, _, u1, _ := setupSpaceService(t)
	ctx := context.Background()

	sp1, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{TemplateType: "考研"})
	if err != nil {
		t.Fatal(err)
	}

	// Concurrent active-space duplicate mapped to 4093 (not raw 5000).
	spRepo.CreateErr = apperr.ErrDuplicate
	if _, err := svc.CreateAndActivate(ctx, u1.PublicID, space.CreateInput{Name: "并发空间"}); !errors.Is(
		err,
		apperr.ErrConflict,
	) {
		t.Fatalf("CreateAndActivate(dup) error = %v, want 4093", err)
	}
	spRepo.CreateErr = nil

	spRepo.SetActiveErr = apperr.ErrDuplicate
	if _, err := svc.Activate(ctx, u1.PublicID, sp1.PublicID); !errors.Is(err, apperr.ErrConflict) {
		t.Fatalf("Activate(dup) error = %v, want 4093", err)
	}
	spRepo.SetActiveErr = nil

	// Space & persona VARCHAR strict-mode length caps return 4000.
	badCreates := []space.CreateInput{
		{Name: strings.Repeat("空", 129)},
		{Name: "ok", Goal: strings.Repeat("目", 256)},
		{Name: "ok", Description: strings.Repeat("描", 501)},
	}
	for i, bad := range badCreates {
		if _, err := svc.CreateAndActivate(ctx, u1.PublicID, bad); !errors.Is(err, apperr.Invalid("")) {
			t.Fatalf("CreateAndActivate bad %d error = %v, want 4000", i, err)
		}
	}
	longGoal := strings.Repeat("目", 256)
	if _, err := svc.Update(ctx, u1.PublicID, sp1.PublicID, space.UpdateInput{Goal: &longGoal}); !errors.Is(
		err,
		apperr.Invalid(""),
	) {
		t.Fatalf("Update(long goal) error = %v, want 4000", err)
	}
	badPersonas := []space.PersonaInput{
		{AssistantName: strings.Repeat("助", 65)},
		{AssistantName: "ok", AvatarKey: strings.Repeat("a", 65)},
		{AssistantName: "ok", Bio: strings.Repeat("简", 501)},
	}
	for i, bad := range badPersonas {
		if _, err := svc.UpdatePersona(ctx, u1.PublicID, sp1.PublicID, bad); !errors.Is(err, apperr.Invalid("")) {
			t.Fatalf("UpdatePersona bad %d error = %v, want 4000", i, err)
		}
	}
}
