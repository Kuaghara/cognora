package space_test

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/space"
	"github.com/Kuaghara/complection/business-api/internal/space/spacefake"
)

type testHarness struct {
	repo     *spacefake.Repository
	service  space.Service
	now      time.Time
	sequence int
}

func newHarness(t *testing.T) *testHarness {
	t.Helper()
	h := &testHarness{
		repo: spacefake.NewRepository(),
		now:  time.Date(2026, 11, 21, 8, 0, 0, 0, time.UTC),
	}
	service, err := space.NewService(
		h.repo,
		space.WithClock(func() time.Time { return h.now }),
		space.WithIDGenerator(func() (string, error) {
			h.sequence++
			return fmt.Sprintf("sp_%023d", h.sequence), nil
		}),
	)
	if err != nil {
		t.Fatalf("create space service: %v", err)
	}
	h.service = service
	return h
}

func (h *testHarness) create(userID, name, template string) space.Space {
	item, err := h.service.CreateAndActivate(context.Background(), userID, space.CreateSpaceInput{
		Name:         name,
		TemplateType: template,
	})
	if err != nil {
		panic(fmt.Sprintf("create space for %s: %v", userID, err))
	}
	return item
}

func TestCreateAndActivateReplacesOnlyPreviousActiveSpace(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()

	first := h.create("user-a", "考研冲刺", "考研")
	h.now = h.now.Add(time.Minute)
	second := h.create("user-a", "英语六级", "四六级")

	current, err := h.service.GetCurrentSpace(ctx, "user-a")
	if err != nil {
		t.Fatalf("get current space: %v", err)
	}
	if current.ID != second.ID {
		t.Fatalf("current space = %q, want %q", current.ID, second.ID)
	}

	spaces, err := h.service.ListSpaces(ctx, "user-a")
	if err != nil {
		t.Fatalf("list spaces: %v", err)
	}
	if len(spaces) != 2 {
		t.Fatalf("space count = %d, want 2", len(spaces))
	}
	firstStored := spaceByID(t, spaces, first.ID)
	secondStored := spaceByID(t, spaces, second.ID)
	if firstStored.IsActive {
		t.Fatal("first space remained active")
	}
	if !secondStored.IsActive {
		t.Fatal("second space is not active")
	}
}

func TestEveryOperationRejectsMissingActor(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()

	tests := []struct {
		name string
		call func() error
	}{
		{name: "list", call: func() error { _, err := h.service.ListSpaces(ctx, ""); return err }},
		{name: "current", call: func() error { _, err := h.service.GetCurrentSpace(ctx, ""); return err }},
		{name: "create", call: func() error {
			_, err := h.service.CreateAndActivate(ctx, "", space.CreateSpaceInput{})
			return err
		}},
		{name: "update", call: func() error {
			_, err := h.service.UpdateSpace(ctx, "", "sp", space.UpdateSpaceInput{})
			return err
		}},
		{name: "delete", call: func() error {
			return h.service.SoftDeleteSpace(ctx, "", "sp")
		}},
		{name: "activate", call: func() error {
			_, err := h.service.ActivateSpace(ctx, "", "sp")
			return err
		}},
		{name: "get persona", call: func() error {
			_, err := h.service.GetAssistantPersona(ctx, "", "sp")
			return err
		}},
		{name: "update persona", call: func() error {
			_, err := h.service.UpdateAssistantPersona(ctx, "", "sp", space.UpdateAssistantPersonaInput{})
			return err
		}},
		{name: "get config", call: func() error {
			_, err := h.service.GetWorkspaceConfig(ctx, "", "sp")
			return err
		}},
		{name: "update config", call: func() error {
			_, err := h.service.UpdateWorkspaceConfig(ctx, "", "sp", nil)
			return err
		}},
		{name: "get feature", call: func() error {
			_, err := h.service.GetFeatureData(ctx, "", "sp", space.FeaturePostgradPastExamCheckin)
			return err
		}},
		{name: "put feature", call: func() error {
			_, err := h.service.PutFeatureData(ctx, "", "sp", space.FeaturePostgradPastExamCheckin, json.RawMessage(`{}`))
			return err
		}},
		{name: "delete feature", call: func() error {
			return h.service.DeleteFeatureData(ctx, "", "sp", space.FeaturePostgradPastExamCheckin)
		}},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			if err := test.call(); !errors.Is(err, space.ErrInvalidActorID) {
				t.Fatalf("error = %v, want ErrInvalidActorID", err)
			}
		})
	}
}

func TestCrossUserAccessIsAlwaysNotFound(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	owned := h.create("user-a", "考研冲刺", "考研")
	other := h.create("user-b", "英语学习", "四六级")

	list, err := h.service.ListSpaces(ctx, "user-b")
	if err != nil {
		t.Fatalf("list user-b spaces: %v", err)
	}
	if len(list) != 1 || list[0].ID != other.ID {
		t.Fatalf("user-b spaces = %+v", list)
	}

	name := "hijacked"
	checks := []struct {
		name string
		call func() error
	}{
		{name: "update", call: func() error {
			_, err := h.service.UpdateSpace(ctx, "user-b", owned.ID, space.UpdateSpaceInput{Name: &name})
			return err
		}},
		{name: "delete", call: func() error { return h.service.SoftDeleteSpace(ctx, "user-b", owned.ID) }},
		{name: "activate", call: func() error {
			_, err := h.service.ActivateSpace(ctx, "user-b", owned.ID)
			return err
		}},
		{name: "get persona", call: func() error {
			_, err := h.service.GetAssistantPersona(ctx, "user-b", owned.ID)
			return err
		}},
		{name: "update persona", call: func() error {
			_, err := h.service.UpdateAssistantPersona(ctx, "user-b", owned.ID, space.UpdateAssistantPersonaInput{
				AssistantName: "入侵",
			})
			return err
		}},
		{name: "get config", call: func() error {
			_, err := h.service.GetWorkspaceConfig(ctx, "user-b", owned.ID)
			return err
		}},
		{name: "update config", call: func() error {
			_, err := h.service.UpdateWorkspaceConfig(ctx, "user-b", owned.ID, []string{space.FeaturePhotoSolve})
			return err
		}},
		{name: "get feature", call: func() error {
			_, err := h.service.GetFeatureData(ctx, "user-b", owned.ID, space.FeaturePostgradPastExamCheckin)
			return err
		}},
		{name: "put feature", call: func() error {
			_, err := h.service.PutFeatureData(
				ctx,
				"user-b",
				owned.ID,
				space.FeaturePostgradPastExamCheckin,
				json.RawMessage(`{"attack":true}`),
			)
			return err
		}},
		{name: "delete feature", call: func() error {
			return h.service.DeleteFeatureData(ctx, "user-b", owned.ID, space.FeaturePostgradPastExamCheckin)
		}},
	}

	for _, check := range checks {
		t.Run(check.name, func(t *testing.T) {
			if err := check.call(); !errors.Is(err, space.ErrSpaceNotFound) {
				t.Fatalf("error = %v, want ErrSpaceNotFound", err)
			}
		})
	}
}

func TestActivationFailureKeepsPreviousActiveSpace(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	first := h.create("user-a", "高数", "考研")
	second := h.create("user-a", "英语", "四六级")

	injected := errors.New("injected activation failure")
	h.repo.FailNextActivation(injected)
	if _, err := h.service.ActivateSpace(ctx, "user-a", first.ID); !errors.Is(err, injected) {
		t.Fatalf("activate error = %v, want injected failure", err)
	}

	current, err := h.service.GetCurrentSpace(ctx, "user-a")
	if err != nil {
		t.Fatalf("get current after rollback: %v", err)
	}
	if current.ID != second.ID {
		t.Fatalf("current = %q after rollback, want %q", current.ID, second.ID)
	}

	spaces, err := h.service.ListSpaces(ctx, "user-a")
	if err != nil {
		t.Fatalf("list after rollback: %v", err)
	}
	if spaceByID(t, spaces, first.ID).IsActive {
		t.Fatal("failed activation left target active")
	}
}

func TestConcurrentActivationsLeaveExactlyOneActiveSpace(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	first := h.create("user-a", "一", "考研")
	second := h.create("user-a", "二", "考研")
	third := h.create("user-a", "三", "考研")

	ids := []string{first.ID, second.ID, third.ID, first.ID, second.ID, third.ID}
	errs := make(chan error, len(ids))
	var wg sync.WaitGroup
	for _, id := range ids {
		id := id
		wg.Add(1)
		go func() {
			defer wg.Done()
			_, err := h.service.ActivateSpace(ctx, "user-a", id)
			errs <- err
		}()
	}
	wg.Wait()
	close(errs)
	for err := range errs {
		if err != nil {
			t.Fatalf("concurrent activation failed: %v", err)
		}
	}

	spaces, err := h.service.ListSpaces(ctx, "user-a")
	if err != nil {
		t.Fatalf("list spaces: %v", err)
	}
	active := 0
	for _, item := range spaces {
		if item.IsActive {
			active++
		}
	}
	if active != 1 {
		t.Fatalf("active spaces = %d, want exactly 1", active)
	}
}

func TestSoftDeleteHidesSpaceAndAllSubresources(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	first := h.create("user-a", "保留", "考研")
	doomed := h.create("user-a", "删除", "四六级")

	if _, err := h.service.PutFeatureData(
		ctx,
		"user-a",
		doomed.ID,
		space.FeaturePostgradPastExamCheckin,
		json.RawMessage(`{"minutes":30}`),
	); err != nil {
		t.Fatalf("seed feature data: %v", err)
	}
	if err := h.service.SoftDeleteSpace(ctx, "user-a", doomed.ID); err != nil {
		t.Fatalf("soft delete: %v", err)
	}

	spaces, err := h.service.ListSpaces(ctx, "user-a")
	if err != nil {
		t.Fatalf("list spaces: %v", err)
	}
	if len(spaces) != 1 || spaces[0].ID != first.ID {
		t.Fatalf("visible spaces = %+v", spaces)
	}
	if _, err := h.service.GetCurrentSpace(ctx, "user-a"); !errors.Is(err, space.ErrNoActiveSpace) {
		t.Fatalf("current error = %v, want ErrNoActiveSpace", err)
	}
	if _, err := h.service.ActivateSpace(ctx, "user-a", doomed.ID); !errors.Is(err, space.ErrSpaceNotFound) {
		t.Fatalf("activate deleted error = %v, want ErrSpaceNotFound", err)
	}

	checks := []struct {
		name string
		call func() error
	}{
		{name: "persona", call: func() error {
			_, err := h.service.GetAssistantPersona(ctx, "user-a", doomed.ID)
			return err
		}},
		{name: "config", call: func() error {
			_, err := h.service.GetWorkspaceConfig(ctx, "user-a", doomed.ID)
			return err
		}},
		{name: "feature", call: func() error {
			_, err := h.service.GetFeatureData(ctx, "user-a", doomed.ID, space.FeaturePostgradPastExamCheckin)
			return err
		}},
	}
	for _, check := range checks {
		t.Run(check.name, func(t *testing.T) {
			if err := check.call(); !errors.Is(err, space.ErrSpaceNotFound) {
				t.Fatalf("error = %v, want ErrSpaceNotFound", err)
			}
		})
	}
}

func TestUpdateSpaceIsPartialAndCanClearTargetDate(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	target := time.Date(2026, 12, 26, 15, 30, 0, 0, time.FixedZone("CST", 8*60*60))
	created, err := h.service.CreateAndActivate(ctx, "user-a", space.CreateSpaceInput{
		Name:         "考研",
		Description:  "初始描述",
		Goal:         "初始目标",
		TemplateType: "考研",
		TargetDate:   &target,
	})
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	if created.TargetDate == nil || created.TargetDate.Hour() != 0 || created.TargetDate.Location() != time.UTC {
		t.Fatalf("target date was not normalized: %v", created.TargetDate)
	}

	name := "考研强化"
	goal := "完成高数强化"
	updated, err := h.service.UpdateSpace(ctx, "user-a", created.ID, space.UpdateSpaceInput{
		Name: &name,
		Goal: &goal,
	})
	if err != nil {
		t.Fatalf("update: %v", err)
	}
	if updated.Name != name || updated.Goal != goal || updated.Description != "初始描述" {
		t.Fatalf("partial update result = %+v", updated)
	}

	cleared, err := h.service.UpdateSpace(ctx, "user-a", created.ID, space.UpdateSpaceInput{
		ClearTargetDate: true,
	})
	if err != nil {
		t.Fatalf("clear target date: %v", err)
	}
	if cleared.TargetDate != nil {
		t.Fatalf("target date = %v, want nil", cleared.TargetDate)
	}

	if _, err := h.service.UpdateSpace(ctx, "user-a", created.ID, space.UpdateSpaceInput{}); !errors.Is(
		err,
		space.ErrInvalidSpaceInput,
	) {
		t.Fatalf("empty patch error = %v, want ErrInvalidSpaceInput", err)
	}
}

func TestCreateNormalizesTemplateAndDefaultName(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()

	created, err := h.service.CreateAndActivate(ctx, "user-a", space.CreateSpaceInput{
		Name:         "我的英语计划",
		TemplateType: "unknown",
	})
	if err != nil {
		t.Fatalf("create inferred template: %v", err)
	}
	if created.TemplateType != "四六级" {
		t.Fatalf("template = %q, want 四六级", created.TemplateType)
	}

	defaultNamed, err := h.service.CreateAndActivate(ctx, "user-a", space.CreateSpaceInput{
		TemplateType: "考研",
	})
	if err != nil {
		t.Fatalf("create default name: %v", err)
	}
	if defaultNamed.Name != "考研空间" {
		t.Fatalf("default name = %q, want 考研空间", defaultNamed.Name)
	}
}

func TestAssistantPersonaDefaultsAndUpdate(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	item := h.create("user-a", "考研", "考研")

	defaultPersona, err := h.service.GetAssistantPersona(ctx, "user-a", item.ID)
	if err != nil {
		t.Fatalf("get default persona: %v", err)
	}
	if defaultPersona.AssistantName != space.DefaultAssistantName {
		t.Fatalf("default assistant name = %q", defaultPersona.AssistantName)
	}

	updated, err := h.service.UpdateAssistantPersona(ctx, "user-a", item.ID, space.UpdateAssistantPersonaInput{
		AssistantName: "  小知  ",
		AvatarKey:     " avatar-green ",
		Bio:           "  负责考研复习规划  ",
	})
	if err != nil {
		t.Fatalf("update persona: %v", err)
	}
	if updated.AssistantName != "小知" || updated.AvatarKey != "avatar-green" || updated.Bio != "负责考研复习规划" {
		t.Fatalf("updated persona = %+v", updated)
	}

	stored, err := h.service.GetAssistantPersona(ctx, "user-a", item.ID)
	if err != nil {
		t.Fatalf("get updated persona: %v", err)
	}
	if stored.AssistantName != "小知" {
		t.Fatalf("stored persona = %+v", stored)
	}

	if _, err := h.service.UpdateAssistantPersona(
		ctx,
		"user-a",
		item.ID,
		space.UpdateAssistantPersonaInput{AssistantName: "  "},
	); !errors.Is(err, space.ErrInvalidAssistantPersona) {
		t.Fatalf("empty persona error = %v, want ErrInvalidAssistantPersona", err)
	}
}

func TestWorkspaceConfigDefaultsNormalizationAndLimit(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	item := h.create("user-a", "考研", "考研")

	defaultConfig, err := h.service.GetWorkspaceConfig(ctx, "user-a", item.ID)
	if err != nil {
		t.Fatalf("get default config: %v", err)
	}
	if !slices.Equal(defaultConfig.SecondaryFeatures, space.DefaultSecondaryFeatures("考研")) {
		t.Fatalf("default config = %v", defaultConfig.SecondaryFeatures)
	}

	updated, err := h.service.UpdateWorkspaceConfig(ctx, "user-a", item.ID, []string{
		" photo_solve ",
		"voice_recognition",
		"photo_solve",
		"more_placeholder",
	})
	if err != nil {
		t.Fatalf("update config: %v", err)
	}
	want := []string{
		space.FeaturePhotoSolve,
		space.FeatureWrongbookQuick,
		space.FeatureCommonResourceList,
	}
	if !slices.Equal(updated.SecondaryFeatures, want) {
		t.Fatalf("normalized features = %v, want %v", updated.SecondaryFeatures, want)
	}

	if _, err := h.service.UpdateWorkspaceConfig(
		ctx,
		"user-a",
		item.ID,
		[]string{"not_allowed"},
	); !errors.Is(err, space.ErrInvalidFeatureCode) {
		t.Fatalf("unknown feature error = %v, want ErrInvalidFeatureCode", err)
	}

	codes := space.SupportedFeatureCodes()
	if len(codes) == 0 {
		t.Fatal("secondary feature allowlist is empty")
	}
	atLimit := make([]string, space.MaxSecondaryFeatures)
	for index := range atLimit {
		atLimit[index] = codes[index%len(codes)]
	}
	if _, err := h.service.UpdateWorkspaceConfig(ctx, "user-a", item.ID, atLimit); err != nil {
		t.Fatalf("24-item config should succeed: %v", err)
	}

	tooMany := make([]string, space.MaxSecondaryFeatures+1)
	for index := range tooMany {
		tooMany[index] = fmt.Sprintf("invalid_%02d", index)
	}
	if _, err := h.service.UpdateWorkspaceConfig(
		ctx,
		"user-a",
		item.ID,
		tooMany,
	); !errors.Is(err, space.ErrTooManyFeatures) {
		t.Fatalf("over-limit config error = %v, want ErrTooManyFeatures", err)
	}
	if _, err := h.service.UpdateWorkspaceConfig(ctx, "user-a", item.ID, codes); err != nil {
		t.Fatalf("allowlisted config should succeed: %v", err)
	}

	emptyUpdate, err := h.service.UpdateWorkspaceConfig(ctx, "user-a", item.ID, nil)
	if err != nil {
		t.Fatalf("empty config update: %v", err)
	}
	if !slices.Equal(emptyUpdate.SecondaryFeatures, space.DefaultSecondaryFeatures("考研")) {
		t.Fatalf("empty config did not fall back to defaults: %v", emptyUpdate.SecondaryFeatures)
	}
}

func TestFeatureDataIsScopedUniqueAndValidated(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	owned := h.create("user-a", "考研", "考研")
	sameOwner := h.create("user-a", "第二空间", "考研")
	otherOwner := h.create("user-b", "英语", "四六级")

	first, err := h.service.PutFeatureData(
		ctx,
		"user-a",
		owned.ID,
		space.FeaturePostgradPastExamCheckin,
		json.RawMessage(`{"minutes": 30}`),
	)
	if err != nil {
		t.Fatalf("put feature: %v", err)
	}
	if first.FeatureCode != space.FeaturePostgradPastExamCheckin {
		t.Fatalf("stored feature = %+v", first)
	}

	second, err := h.service.PutFeatureData(
		ctx,
		"user-a",
		owned.ID,
		space.FeaturePostgradPastExamCheckin,
		json.RawMessage(`{"minutes": 45}`),
	)
	if err != nil {
		t.Fatalf("upsert feature: %v", err)
	}
	if string(second.Payload) != `{"minutes": 45}` {
		t.Fatalf("updated payload = %s", second.Payload)
	}
	loaded, err := h.service.GetFeatureData(ctx, "user-a", owned.ID, space.FeaturePostgradPastExamCheckin)
	if err != nil {
		t.Fatalf("get feature: %v", err)
	}
	if string(loaded.Payload) != `{"minutes": 45}` {
		t.Fatalf("loaded payload = %s", loaded.Payload)
	}

	if _, err := h.service.PutFeatureData(
		ctx,
		"user-b",
		otherOwner.ID,
		space.FeaturePostgradPastExamCheckin,
		json.RawMessage(`{"minutes": 99}`),
	); err != nil {
		t.Fatalf("put same feature code for another user: %v", err)
	}
	otherLoaded, err := h.service.GetFeatureData(ctx, "user-b", otherOwner.ID, space.FeaturePostgradPastExamCheckin)
	if err != nil {
		t.Fatalf("get other user's feature: %v", err)
	}
	if string(otherLoaded.Payload) != `{"minutes": 99}` {
		t.Fatalf("other user's payload = %s", otherLoaded.Payload)
	}
	ownedLoaded, err := h.service.GetFeatureData(ctx, "user-a", owned.ID, space.FeaturePostgradPastExamCheckin)
	if err != nil {
		t.Fatalf("get original feature after other user's write: %v", err)
	}
	if string(ownedLoaded.Payload) != `{"minutes": 45}` {
		t.Fatalf("original payload changed to %s", ownedLoaded.Payload)
	}

	if _, err := h.service.GetFeatureData(ctx, "user-b", owned.ID, space.FeaturePostgradPastExamCheckin); !errors.Is(
		err,
		space.ErrSpaceNotFound,
	) {
		t.Fatalf("cross-user feature error = %v, want ErrSpaceNotFound", err)
	}
	if _, err := h.service.PutFeatureData(
		ctx,
		"user-a",
		owned.ID,
		"not_allowed",
		json.RawMessage(`{}`),
	); !errors.Is(err, space.ErrInvalidFeatureCode) {
		t.Fatalf("invalid feature code error = %v", err)
	}
	if _, err := h.service.PutFeatureData(
		ctx,
		"user-a",
		owned.ID,
		space.FeaturePostgradSchoolCard,
		json.RawMessage(`{broken`),
	); !errors.Is(err, space.ErrInvalidFeaturePayload) {
		t.Fatalf("invalid payload error = %v", err)
	}

	if err := h.service.DeleteFeatureData(ctx, "user-a", owned.ID, space.FeaturePostgradPastExamCheckin); err != nil {
		t.Fatalf("delete feature: %v", err)
	}
	if _, err := h.service.GetFeatureData(
		ctx,
		"user-a",
		owned.ID,
		space.FeaturePostgradPastExamCheckin,
	); !errors.Is(err, space.ErrFeatureDataNotFound) {
		t.Fatalf("missing feature error = %v, want ErrFeatureDataNotFound", err)
	}
	if err := h.service.DeleteFeatureData(ctx, "user-a", owned.ID, space.FeaturePostgradPastExamCheckin); err != nil {
		t.Fatalf("second delete should be idempotent: %v", err)
	}

	if _, err := h.service.GetFeatureData(ctx, "user-a", sameOwner.ID, space.FeaturePostgradPastExamCheckin); !errors.Is(
		err,
		space.ErrFeatureDataNotFound,
	) {
		t.Fatalf("same user's empty space error = %v, want ErrFeatureDataNotFound", err)
	}
}

func TestFeatureDataRepositoryEnforcesConfiguredLimit(t *testing.T) {
	h := newHarness(t)
	ctx := context.Background()
	item := h.create("user-a", "考研", "考研")

	put := func(code string, payload string) error {
		_, err := h.repo.PutFeatureData(ctx, "user-a", space.FeatureData{
			UserID:      "user-a",
			SpaceID:     item.ID,
			FeatureCode: code,
			Payload:     json.RawMessage(payload),
			UpdatedAt:   h.now,
		}, 2)
		return err
	}

	if err := put("first", `{"value":1}`); err != nil {
		t.Fatalf("put first feature: %v", err)
	}
	if err := put("second", `{"value":2}`); err != nil {
		t.Fatalf("put second feature: %v", err)
	}
	if err := put("third", `{"value":3}`); !errors.Is(err, space.ErrFeatureLimitExceeded) {
		t.Fatalf("over-limit error = %v, want ErrFeatureLimitExceeded", err)
	}
	if err := put("first", `{"value":10}`); err != nil {
		t.Fatalf("updating an existing feature at the limit should succeed: %v", err)
	}
}

func TestCreateRetriesGeneratedIDCollision(t *testing.T) {
	repo := spacefake.NewRepository()
	existing, err := space.NewService(
		repo,
		space.WithIDGenerator(func() (string, error) { return "sp_00000000000000000000000a", nil }),
	)
	if err != nil {
		t.Fatalf("create seed service: %v", err)
	}
	if _, err := existing.CreateAndActivate(context.Background(), "user-a", space.CreateSpaceInput{
		TemplateType: "考研",
	}); err != nil {
		t.Fatalf("seed space: %v", err)
	}

	attempts := 0
	service, err := space.NewService(repo, space.WithIDGenerator(func() (string, error) {
		attempts++
		if attempts == 1 {
			return "sp_00000000000000000000000a", nil
		}
		return "sp_00000000000000000000000b", nil
	}))
	if err != nil {
		t.Fatalf("create service: %v", err)
	}
	created, err := service.CreateAndActivate(context.Background(), "user-a", space.CreateSpaceInput{
		TemplateType: "考研",
	})
	if err != nil {
		t.Fatalf("create after collision: %v", err)
	}
	if attempts != 2 || created.ID != "sp_00000000000000000000000b" {
		t.Fatalf("attempts = %d, created ID = %q", attempts, created.ID)
	}
}

func spaceByID(t *testing.T, spaces []space.Space, id string) space.Space {
	t.Helper()
	for _, item := range spaces {
		if item.ID == id {
			return item
		}
	}
	t.Fatalf("space %q not found in %+v", id, spaces)
	return space.Space{}
}
