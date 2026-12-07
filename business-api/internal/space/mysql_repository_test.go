package space

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	mysqldriver "github.com/go-sql-driver/mysql"
)

func TestMySQLRepositoryListSpacesMapsRows(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	createdAt := time.Date(2026, 11, 1, 1, 0, 0, 0, time.UTC)
	updatedAt := createdAt.Add(time.Hour)
	targetDate := time.Date(2026, 12, 20, 0, 0, 0, 0, time.UTC)

	mock.ExpectQuery("SELECT[\\s\\S]+FROM learning_spaces AS s[\\s\\S]+WHERE u.public_id = \\? AND u.is_deleted = 0 AND s.is_deleted = 0").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{
			"public_id", "user_public_id", "name", "template_type", "goal",
			"target_date", "description", "is_active", "is_deleted",
			"created_at", "updated_at",
		}).AddRow(
			"spc_public", "usr_actor", "考研空间", "考研", "上岸",
			targetDate, "desc", true, false, createdAt, updatedAt,
		))

	items, err := repository.ListSpaces(context.Background(), "usr_actor")
	if err != nil {
		t.Fatalf("ListSpaces() error = %v", err)
	}
	if len(items) != 1 {
		t.Fatalf("ListSpaces() returned %d items", len(items))
	}
	item := items[0]
	if item.ID != "spc_public" || item.UserID != "usr_actor" || !item.IsActive {
		t.Fatalf("space = %#v", item)
	}
	if item.TargetDate == nil || !item.TargetDate.Equal(targetDate) {
		t.Fatalf("target date = %v", item.TargetDate)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetSpaceScopesByUserAndSoftDelete(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	mock.ExpectQuery("SELECT[\\s\\S]+FROM learning_spaces AS s[\\s\\S]+WHERE u.public_id = \\? AND u.is_deleted = 0[\\s\\S]+s.public_id = \\? AND s.is_deleted = 0").
		WithArgs("usr_other", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"id"}))

	_, err := repository.GetSpace(context.Background(), "usr_other", "spc_target")
	if !errors.Is(err, ErrSpaceNotFound) {
		t.Fatalf("error = %v, want ErrSpaceNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateAndActivateSpace(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	targetDate := time.Date(2026, 12, 20, 0, 0, 0, 0, time.UTC)
	item := Space{
		ID:           "spc_0123456789012345678901",
		UserID:       "usr_actor",
		Name:         "考研空间",
		Description:  "desc",
		Goal:         "上岸",
		TemplateType: "考研",
		TargetDate:   &targetDate,
		IsActive:     true,
		CreatedAt:    now,
		UpdatedAt:    now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM users[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(7))
	mock.ExpectExec("UPDATE learning_spaces[\\s\\S]+SET is_active = 0").
		WithArgs(now, int64(7)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO learning_spaces").
		WithArgs(
			item.ID, int64(7), item.Name, item.TemplateType, item.Goal,
			targetDate, item.Description, now, now,
		).
		WillReturnResult(sqlmock.NewResult(4, 1))
	mock.ExpectCommit()

	stored, err := repository.CreateAndActivateSpace(context.Background(), "usr_actor", item)
	if err != nil {
		t.Fatalf("CreateAndActivateSpace() error = %v", err)
	}
	if stored.ID != item.ID || !stored.IsActive || stored.UserID != "usr_actor" {
		t.Fatalf("stored space = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateActivationFailureRollsBack(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := Space{
		ID:           "spc_0123456789012345678901",
		UserID:       "usr_actor",
		Name:         "考研空间",
		TemplateType: "考研",
		IsActive:     true,
		CreatedAt:    now,
		UpdatedAt:    now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM users[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(7))
	mock.ExpectExec("UPDATE learning_spaces[\\s\\S]+SET is_active = 0").
		WithArgs(now, int64(7)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO learning_spaces").
		WillReturnError(&mysqldriver.MySQLError{
			Number:  1062,
			Message: "Duplicate entry for key 'learning_spaces.uk_spaces_public_id'",
		})
	mock.ExpectRollback()

	_, err := repository.CreateAndActivateSpace(context.Background(), "usr_actor", item)
	if !errors.Is(err, ErrSpaceConflict) {
		t.Fatalf("error = %v, want ErrSpaceConflict", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateRejectsUnknownActor(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM users[\\s\\S]+FOR UPDATE").
		WithArgs("usr_missing").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectRollback()

	_, err := repository.CreateAndActivateSpace(context.Background(), "usr_missing", Space{
		ID:           "spc_0123456789012345678901",
		UserID:       "usr_missing",
		Name:         "空间",
		TemplateType: "自定义",
		IsActive:     true,
		CreatedAt:    now,
		UpdatedAt:    now,
	})
	if !errors.Is(err, ErrSpaceNotFound) {
		t.Fatalf("error = %v, want ErrSpaceNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryActivateSpaceDeactivatesThenActivates(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM users[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(7))
	mock.ExpectQuery("SELECT[\\s\\S]+s.id, u.id[\\s\\S]+FROM learning_spaces AS s[\\s\\S]+s.public_id = \\? AND s.is_deleted = 0 FOR UPDATE").
		WithArgs("usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{
			"space_id", "user_id", "public_id", "user_public_id", "name",
			"template_type", "goal", "target_date", "description", "is_active",
			"is_deleted", "created_at", "updated_at",
		}).AddRow(
			4, 7, "spc_target", "usr_actor", "目标空间", "考研", "上岸",
			nil, "desc", false, false, now, now,
		))
	mock.ExpectExec("UPDATE learning_spaces[\\s\\S]+is_active = 0[\\s\\S]+id <> \\?").
		WithArgs(now, int64(7), int64(4)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE learning_spaces[\\s\\S]+is_active = 1[\\s\\S]+id = \\? AND user_id = \\?").
		WithArgs(now, int64(4), int64(7)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	item, err := repository.ActivateSpace(context.Background(), "usr_actor", "spc_target", now)
	if err != nil {
		t.Fatalf("ActivateSpace() error = %v", err)
	}
	if !item.IsActive || item.ID != "spc_target" || item.UpdatedAt != now {
		t.Fatalf("activated space = %#v", item)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetWorkspaceConfigMapsJSON(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	updatedAt := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	mock.ExpectQuery("SELECT c.secondary_features_json, c.updated_at[\\s\\S]+LEFT JOIN space_workspace_configs").
		WithArgs("usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"secondary_features_json", "updated_at"}).
			AddRow([]byte(`["plan","wrongbook"]`), updatedAt))

	config, err := repository.GetWorkspaceConfig(context.Background(), "usr_actor", "spc_target")
	if err != nil {
		t.Fatalf("GetWorkspaceConfig() error = %v", err)
	}
	if len(config.SecondaryFeatures) != 2 || config.SecondaryFeatures[0] != "plan" || config.UpdatedAt != updatedAt {
		t.Fatalf("config = %#v", config)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetAssistantPersonaDistinguishesMissingSpace(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	mock.ExpectQuery("SELECT p.assistant_name, p.avatar_key, p.bio, p.updated_at[\\s\\S]+LEFT JOIN assistant_personas").
		WithArgs("usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{
			"assistant_name", "avatar_key", "bio", "updated_at",
		}).AddRow(nil, nil, nil, nil))

	_, err := repository.GetAssistantPersona(context.Background(), "usr_actor", "spc_target")
	if !errors.Is(err, ErrAssistantPersonaNotFound) {
		t.Fatalf("error = %v, want ErrAssistantPersonaNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryPutFeatureDataEnforcesLimitAtomically(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := FeatureData{
		UserID:      "usr_actor",
		SpaceID:     "spc_target",
		FeatureCode: "wrongbook_quick",
		Payload:     json.RawMessage(`{"items":1}`),
		UpdatedAt:   now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u.id, s.id[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM space_feature_data[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), item.FeatureCode).
		WillReturnError(sql.ErrNoRows)
	mock.ExpectQuery("SELECT COUNT\\(\\*\\)[\\s\\S]+FROM space_feature_data").
		WithArgs(int64(7), int64(4)).
		WillReturnRows(sqlmock.NewRows([]string{"count"}).AddRow(MaxFeatureDataEntries))
	mock.ExpectRollback()

	_, err := repository.PutFeatureData(context.Background(), "usr_actor", item, MaxFeatureDataEntries)
	if !errors.Is(err, ErrFeatureLimitExceeded) {
		t.Fatalf("error = %v, want ErrFeatureLimitExceeded", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryPutFeatureDataUpdatesExistingWithoutLimitCheck(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := FeatureData{
		UserID:      "usr_actor",
		SpaceID:     "spc_target",
		FeatureCode: "wrongbook_quick",
		Payload:     json.RawMessage(`{"items":2}`),
		UpdatedAt:   now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u.id, s.id[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectQuery("SELECT id[\\s\\S]+FROM space_feature_data[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), item.FeatureCode).
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(19))
	mock.ExpectExec("UPDATE space_feature_data").
		WithArgs([]byte(item.Payload), now, int64(19), int64(7), int64(4)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	stored, err := repository.PutFeatureData(context.Background(), "usr_actor", item, MaxFeatureDataEntries)
	if err != nil {
		t.Fatalf("PutFeatureData() error = %v", err)
	}
	if string(stored.Payload) != string(item.Payload) || stored.UpdatedAt != now {
		t.Fatalf("stored feature = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetFeatureDataMapsJSON(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	updatedAt := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	mock.ExpectQuery("SELECT f.payload_json, f.updated_at[\\s\\S]+LEFT JOIN space_feature_data").
		WithArgs("wrongbook_quick", "usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"payload_json", "updated_at"}).
			AddRow([]byte(`{"items":[1,2]}`), updatedAt))

	item, err := repository.GetFeatureData(context.Background(), "usr_actor", "spc_target", "wrongbook_quick")
	if err != nil {
		t.Fatalf("GetFeatureData() error = %v", err)
	}
	if string(item.Payload) != `{"items":[1,2]}` || item.UpdatedAt != updatedAt {
		t.Fatalf("feature data = %#v", item)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetFeatureDataDistinguishesMissingEntry(t *testing.T) {
	repository, mock := newSpaceMySQLMock(t)
	mock.ExpectQuery("SELECT f.payload_json, f.updated_at[\\s\\S]+LEFT JOIN space_feature_data").
		WithArgs("wrongbook_quick", "usr_actor", "spc_target").
		WillReturnRows(sqlmock.NewRows([]string{"payload_json", "updated_at"}).AddRow(nil, nil))

	_, err := repository.GetFeatureData(context.Background(), "usr_actor", "spc_target", "wrongbook_quick")
	if !errors.Is(err, ErrFeatureDataNotFound) {
		t.Fatalf("error = %v, want ErrFeatureDataNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func newSpaceMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
	t.Helper()
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	repository, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatalf("NewMySQLRepository() error = %v", err)
	}
	return repository, mock
}
