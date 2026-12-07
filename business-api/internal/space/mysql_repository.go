package space

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

var _ Repository = (*MySQLRepository)(nil)

// MySQLRepository persists spaces and their scoped configuration on MySQL.
// Every public operation resolves the authenticated user through users.public_id
// and scopes the requested resource through learning_spaces.public_id.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a MySQL-backed space repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("space database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ListSpaces(ctx context.Context, actorUserID string) ([]Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return nil, err
	}
	if strings.TrimSpace(actorUserID) == "" {
		return nil, ErrInvalidActorID
	}
	rows, err := r.db.QueryContext(ctx, `
SELECT
    s.public_id, u.public_id, s.name, s.template_type, s.goal,
    s.target_date, s.description, s.is_active, s.is_deleted,
    s.created_at, s.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
WHERE u.public_id = ? AND u.is_deleted = 0 AND s.is_deleted = 0
ORDER BY s.updated_at DESC, s.public_id ASC
LIMIT 100`, actorUserID)
	if err != nil {
		return nil, fmt.Errorf("list spaces: %w", err)
	}
	defer rows.Close()

	result := make([]Space, 0)
	for rows.Next() {
		item, scanErr := scanSpace(rows)
		if scanErr != nil {
			return nil, scanErr
		}
		result = append(result, item)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate spaces: %w", err)
	}
	return result, nil
}

func (r *MySQLRepository) GetSpace(ctx context.Context, actorUserID, spaceID string) (Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Space{}, err
	}
	record, err := r.getAccessibleSpace(ctx, r.db, actorUserID, spaceID, false)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, err
	}
	return record.space, nil
}

func (r *MySQLRepository) GetCurrentSpace(ctx context.Context, actorUserID string) (Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Space{}, err
	}
	if strings.TrimSpace(actorUserID) == "" {
		return Space{}, ErrInvalidActorID
	}
	row := r.db.QueryRowContext(ctx, `
SELECT
    s.public_id, u.public_id, s.name, s.template_type, s.goal,
    s.target_date, s.description, s.is_active, s.is_deleted,
    s.created_at, s.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.is_active = 1 AND s.is_deleted = 0`, actorUserID)
	item, err := scanSpace(row)
	if errors.Is(err, ErrSpaceNotFound) {
		return Space{}, ErrNoActiveSpace
	}
	if err != nil {
		return Space{}, err
	}
	return item, nil
}

func (r *MySQLRepository) CreateAndActivateSpace(
	ctx context.Context,
	actorUserID string,
	item Space,
) (Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Space{}, err
	}
	if strings.TrimSpace(actorUserID) == "" {
		return Space{}, ErrInvalidActorID
	}
	if item.ID == "" {
		return Space{}, ErrInvalidSpaceID
	}
	if item.UserID != actorUserID || item.IsDeleted {
		return Space{}, ErrSpaceNotFound
	}
	now := item.UpdatedAt
	if now.IsZero() {
		now = time.Now().UTC()
	}
	if item.CreatedAt.IsZero() {
		item.CreatedAt = now
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Space{}, fmt.Errorf("begin create space transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, err := lockUserByPublicID(ctx, tx, actorUserID)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, err
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 0, updated_at = ?
WHERE user_id = ? AND is_deleted = 0 AND is_active = 1`, now, userID); err != nil {
		return Space{}, fmt.Errorf("deactivate previous space: %w", err)
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO learning_spaces
    (public_id, user_id, name, template_type, goal, target_date, description,
     is_active, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)`,
		item.ID,
		userID,
		item.Name,
		item.TemplateType,
		nullableSpaceString(item.Goal),
		nullableSpaceTime(item.TargetDate),
		nullableSpaceString(item.Description),
		item.CreatedAt,
		now,
	)
	if err != nil {
		return Space{}, mapSpaceDuplicate(err)
	}
	stored := item
	stored.UserID = actorUserID
	stored.IsActive = true
	stored.IsDeleted = false
	stored.UpdatedAt = now
	if err := tx.Commit(); err != nil {
		return Space{}, fmt.Errorf("commit create space transaction: %w", err)
	}
	return stored, nil
}

func (r *MySQLRepository) UpdateSpace(ctx context.Context, actorUserID string, item Space) (Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Space{}, err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Space{}, fmt.Errorf("begin update space transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	record, err := r.getAccessibleSpace(ctx, tx, actorUserID, item.ID, true)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, err
	}
	updated := record.space
	updated.Name = item.Name
	updated.Description = item.Description
	updated.Goal = item.Goal
	updated.TemplateType = item.TemplateType
	updated.TargetDate = cloneSpaceDate(item.TargetDate)
	updated.UpdatedAt = item.UpdatedAt
	if updated.UpdatedAt.IsZero() {
		updated.UpdatedAt = time.Now().UTC()
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE learning_spaces
SET name = ?, template_type = ?, goal = ?, target_date = ?, description = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`,
		updated.Name,
		updated.TemplateType,
		nullableSpaceString(updated.Goal),
		nullableSpaceTime(updated.TargetDate),
		nullableSpaceString(updated.Description),
		updated.UpdatedAt,
		record.internalSpaceID,
		record.internalUserID,
	); err != nil {
		return Space{}, fmt.Errorf("update space: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return Space{}, fmt.Errorf("commit update space transaction: %w", err)
	}
	return updated, nil
}

func (r *MySQLRepository) SoftDeleteSpace(
	ctx context.Context,
	actorUserID, spaceID string,
	deletedAt time.Time,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	if deletedAt.IsZero() {
		deletedAt = time.Now().UTC()
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin delete space transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	record, err := r.getAccessibleSpace(ctx, tx, actorUserID, spaceID, true)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrSpaceNotFound
	}
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 0, is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`,
		deletedAt,
		deletedAt,
		record.internalSpaceID,
		record.internalUserID,
	); err != nil {
		return fmt.Errorf("soft delete space: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit delete space transaction: %w", err)
	}
	return nil
}

func (r *MySQLRepository) ActivateSpace(
	ctx context.Context,
	actorUserID, spaceID string,
	activatedAt time.Time,
) (Space, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Space{}, err
	}
	if activatedAt.IsZero() {
		activatedAt = time.Now().UTC()
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Space{}, fmt.Errorf("begin activate space transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, err := lockUserByPublicID(ctx, tx, actorUserID)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, err
	}
	record, err := r.getAccessibleSpace(ctx, tx, actorUserID, spaceID, true)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, err
	}
	if record.internalUserID != userID {
		return Space{}, ErrSpaceNotFound
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 0, updated_at = ?
WHERE user_id = ? AND is_deleted = 0 AND is_active = 1 AND id <> ?`,
		activatedAt,
		userID,
		record.internalSpaceID,
	); err != nil {
		return Space{}, fmt.Errorf("deactivate previous space: %w", err)
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 1, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`,
		activatedAt,
		record.internalSpaceID,
		userID,
	); err != nil {
		return Space{}, fmt.Errorf("activate space: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return Space{}, fmt.Errorf("commit activate space transaction: %w", err)
	}
	record.space.IsActive = true
	record.space.UpdatedAt = activatedAt
	return record.space, nil
}

func (r *MySQLRepository) GetAssistantPersona(
	ctx context.Context,
	actorUserID, spaceID string,
) (AssistantPersona, error) {
	if err := validateRepoContext(ctx); err != nil {
		return AssistantPersona{}, err
	}
	var (
		assistantName sql.NullString
		avatarKey     sql.NullString
		bio           sql.NullString
		updatedAt     sql.NullTime
	)
	err := r.db.QueryRowContext(ctx, `
SELECT p.assistant_name, p.avatar_key, p.bio, p.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
LEFT JOIN assistant_personas AS p ON p.user_id = s.user_id AND p.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_deleted = 0`,
		actorUserID,
		spaceID,
	).Scan(&assistantName, &avatarKey, &bio, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return AssistantPersona{}, ErrSpaceNotFound
	}
	if err != nil {
		return AssistantPersona{}, fmt.Errorf("get assistant persona: %w", err)
	}
	if !assistantName.Valid {
		return AssistantPersona{}, ErrAssistantPersonaNotFound
	}
	return AssistantPersona{
		UserID:        actorUserID,
		SpaceID:       spaceID,
		AssistantName: assistantName.String,
		AvatarKey:     avatarKey.String,
		Bio:           bio.String,
		UpdatedAt:     updatedAt.Time,
	}, nil
}

func (r *MySQLRepository) UpsertAssistantPersona(
	ctx context.Context,
	actorUserID string,
	persona AssistantPersona,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin persona transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, spaceID, err := lockSpaceIdentity(ctx, tx, actorUserID, persona.SpaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrSpaceNotFound
	}
	if err != nil {
		return err
	}
	updatedAt := persona.UpdatedAt
	if updatedAt.IsZero() {
		updatedAt = time.Now().UTC()
	}
	if _, err := tx.ExecContext(ctx, `
INSERT INTO assistant_personas
    (user_id, space_id, assistant_name, avatar_key, bio, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    assistant_name = ?, avatar_key = ?, bio = ?, updated_at = ?`,
		userID,
		spaceID,
		persona.AssistantName,
		persona.AvatarKey,
		persona.Bio,
		updatedAt,
		updatedAt,
		persona.AssistantName,
		persona.AvatarKey,
		persona.Bio,
		updatedAt,
	); err != nil {
		return fmt.Errorf("upsert assistant persona: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit persona transaction: %w", err)
	}
	return nil
}

func (r *MySQLRepository) GetWorkspaceConfig(
	ctx context.Context,
	actorUserID, spaceID string,
) (WorkspaceConfig, error) {
	if err := validateRepoContext(ctx); err != nil {
		return WorkspaceConfig{}, err
	}
	var (
		rawFeatures []byte
		updatedAt   sql.NullTime
	)
	err := r.db.QueryRowContext(ctx, `
SELECT c.secondary_features_json, c.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
LEFT JOIN space_workspace_configs AS c ON c.user_id = s.user_id AND c.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_deleted = 0`,
		actorUserID,
		spaceID,
	).Scan(&rawFeatures, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return WorkspaceConfig{}, ErrSpaceNotFound
	}
	if err != nil {
		return WorkspaceConfig{}, fmt.Errorf("get workspace config: %w", err)
	}
	if len(rawFeatures) == 0 {
		return WorkspaceConfig{}, ErrWorkspaceConfigNotFound
	}
	var features []string
	if err := json.Unmarshal(rawFeatures, &features); err != nil {
		return WorkspaceConfig{}, fmt.Errorf("decode workspace features: %w", err)
	}
	if features == nil {
		features = []string{}
	}
	return WorkspaceConfig{
		UserID:            actorUserID,
		SpaceID:           spaceID,
		SecondaryFeatures: features,
		UpdatedAt:         updatedAt.Time,
	}, nil
}

func (r *MySQLRepository) UpsertWorkspaceConfig(
	ctx context.Context,
	actorUserID string,
	config WorkspaceConfig,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	if len(config.SecondaryFeatures) > MaxSecondaryFeatures {
		return ErrTooManyFeatures
	}
	features := config.SecondaryFeatures
	if features == nil {
		features = []string{}
	}
	encoded, err := json.Marshal(features)
	if err != nil {
		return fmt.Errorf("encode workspace features: %w", err)
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin workspace config transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, spaceID, err := lockSpaceIdentity(ctx, tx, actorUserID, config.SpaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrSpaceNotFound
	}
	if err != nil {
		return err
	}
	updatedAt := config.UpdatedAt
	if updatedAt.IsZero() {
		updatedAt = time.Now().UTC()
	}
	if _, err := tx.ExecContext(ctx, `
INSERT INTO space_workspace_configs
    (user_id, space_id, secondary_features_json, created_at, updated_at)
VALUES (?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    secondary_features_json = ?, updated_at = ?`,
		userID,
		spaceID,
		encoded,
		updatedAt,
		updatedAt,
		encoded,
		updatedAt,
	); err != nil {
		return fmt.Errorf("upsert workspace config: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit workspace config transaction: %w", err)
	}
	return nil
}

func (r *MySQLRepository) GetFeatureData(
	ctx context.Context,
	actorUserID, spaceID, featureCode string,
) (FeatureData, error) {
	if err := validateRepoContext(ctx); err != nil {
		return FeatureData{}, err
	}
	var (
		payload   []byte
		updatedAt sql.NullTime
	)
	err := r.db.QueryRowContext(ctx, `
SELECT f.payload_json, f.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
LEFT JOIN space_feature_data AS f
  ON f.user_id = s.user_id AND f.space_id = s.id AND f.feature_code = ?
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_deleted = 0`,
		featureCode,
		actorUserID,
		spaceID,
	).Scan(&payload, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return FeatureData{}, ErrSpaceNotFound
	}
	if err != nil {
		return FeatureData{}, fmt.Errorf("get feature data: %w", err)
	}
	if len(payload) == 0 {
		return FeatureData{}, ErrFeatureDataNotFound
	}
	return FeatureData{
		UserID:      actorUserID,
		SpaceID:     spaceID,
		FeatureCode: featureCode,
		Payload:     append(json.RawMessage(nil), payload...),
		UpdatedAt:   updatedAt.Time,
	}, nil
}

func (r *MySQLRepository) PutFeatureData(
	ctx context.Context,
	actorUserID string,
	item FeatureData,
	maxEntries int,
) (FeatureData, error) {
	if err := validateRepoContext(ctx); err != nil {
		return FeatureData{}, err
	}
	if maxEntries <= 0 {
		return FeatureData{}, fmt.Errorf("%w: max entries must be positive", ErrFeatureLimitExceeded)
	}
	if len(item.Payload) == 0 || !json.Valid(item.Payload) {
		return FeatureData{}, ErrInvalidFeaturePayload
	}
	if item.FeatureCode == "" {
		return FeatureData{}, ErrInvalidFeatureCode
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return FeatureData{}, fmt.Errorf("begin feature data transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, spaceID, err := lockSpaceIdentity(ctx, tx, actorUserID, item.SpaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return FeatureData{}, ErrSpaceNotFound
	}
	if err != nil {
		return FeatureData{}, err
	}
	updatedAt := item.UpdatedAt
	if updatedAt.IsZero() {
		updatedAt = time.Now().UTC()
	}

	var existingID int64
	err = tx.QueryRowContext(ctx, `
SELECT id
FROM space_feature_data
WHERE user_id = ? AND space_id = ? AND feature_code = ?
FOR UPDATE`, userID, spaceID, item.FeatureCode).Scan(&existingID)
	switch {
	case err == nil:
		if _, err := tx.ExecContext(ctx, `
UPDATE space_feature_data
SET payload_json = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND space_id = ?`,
			[]byte(item.Payload),
			updatedAt,
			existingID,
			userID,
			spaceID,
		); err != nil {
			return FeatureData{}, fmt.Errorf("update feature data: %w", err)
		}
	case errors.Is(err, sql.ErrNoRows):
		var count int
		if err := tx.QueryRowContext(ctx, `
SELECT COUNT(*)
FROM space_feature_data
WHERE user_id = ? AND space_id = ?`, userID, spaceID).Scan(&count); err != nil {
			return FeatureData{}, fmt.Errorf("count feature data: %w", err)
		}
		if count >= maxEntries {
			return FeatureData{}, fmt.Errorf(
				"%w: space has %d entries, max %d",
				ErrFeatureLimitExceeded,
				count,
				maxEntries,
			)
		}
		if _, err := tx.ExecContext(ctx, `
INSERT INTO space_feature_data
    (user_id, space_id, feature_code, payload_json, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?)`,
			userID,
			spaceID,
			item.FeatureCode,
			[]byte(item.Payload),
			updatedAt,
			updatedAt,
		); err != nil {
			return FeatureData{}, fmt.Errorf("insert feature data: %w", err)
		}
	default:
		return FeatureData{}, fmt.Errorf("lock feature data: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return FeatureData{}, fmt.Errorf("commit feature data transaction: %w", err)
	}
	item.UserID = actorUserID
	item.Payload = append(json.RawMessage(nil), item.Payload...)
	item.UpdatedAt = updatedAt
	return item, nil
}

func (r *MySQLRepository) DeleteFeatureData(
	ctx context.Context,
	actorUserID, spaceID, featureCode string,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin delete feature data transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	record, err := r.getAccessibleSpace(ctx, tx, actorUserID, spaceID, true)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrSpaceNotFound
	}
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `
DELETE FROM space_feature_data
WHERE user_id = ? AND space_id = ? AND feature_code = ?`,
		record.internalUserID,
		record.internalSpaceID,
		featureCode,
	); err != nil {
		return fmt.Errorf("delete feature data: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit delete feature data transaction: %w", err)
	}
	return nil
}

type spaceRecord struct {
	internalSpaceID int64
	internalUserID  int64
	space           Space
}

type spaceQueryer interface {
	QueryRowContext(context.Context, string, ...any) *sql.Row
}

func (r *MySQLRepository) getAccessibleSpace(
	ctx context.Context,
	queryer spaceQueryer,
	actorUserID, spaceID string,
	forUpdate bool,
) (spaceRecord, error) {
	if strings.TrimSpace(actorUserID) == "" {
		return spaceRecord{}, ErrInvalidActorID
	}
	if strings.TrimSpace(spaceID) == "" {
		return spaceRecord{}, ErrInvalidSpaceID
	}
	query := `
SELECT
    s.id, u.id, s.public_id, u.public_id, s.name, s.template_type, s.goal,
    s.target_date, s.description, s.is_active, s.is_deleted,
    s.created_at, s.updated_at
FROM learning_spaces AS s
JOIN users AS u ON u.id = s.user_id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_deleted = 0`
	if forUpdate {
		query += " FOR UPDATE"
	}
	var (
		record      spaceRecord
		goal        sql.NullString
		targetDate  sql.NullTime
		description sql.NullString
	)
	err := queryer.QueryRowContext(ctx, query, actorUserID, spaceID).Scan(
		&record.internalSpaceID,
		&record.internalUserID,
		&record.space.ID,
		&record.space.UserID,
		&record.space.Name,
		&record.space.TemplateType,
		&goal,
		&targetDate,
		&description,
		&record.space.IsActive,
		&record.space.IsDeleted,
		&record.space.CreatedAt,
		&record.space.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return spaceRecord{}, sql.ErrNoRows
	}
	if err != nil {
		return spaceRecord{}, fmt.Errorf("get accessible space: %w", err)
	}
	record.space.Goal = goal.String
	record.space.Description = description.String
	if targetDate.Valid {
		value := targetDate.Time
		record.space.TargetDate = &value
	}
	return record, nil
}

type spaceScanner interface {
	Scan(dest ...any) error
}

func scanSpace(scanner spaceScanner) (Space, error) {
	var (
		item        Space
		goal        sql.NullString
		targetDate  sql.NullTime
		description sql.NullString
	)
	err := scanner.Scan(
		&item.ID,
		&item.UserID,
		&item.Name,
		&item.TemplateType,
		&goal,
		&targetDate,
		&description,
		&item.IsActive,
		&item.IsDeleted,
		&item.CreatedAt,
		&item.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, ErrSpaceNotFound
	}
	if err != nil {
		return Space{}, fmt.Errorf("scan space: %w", err)
	}
	item.Goal = goal.String
	item.Description = description.String
	if targetDate.Valid {
		value := targetDate.Time
		item.TargetDate = &value
	}
	return item, nil
}

func lockUserByPublicID(ctx context.Context, tx *sql.Tx, actorUserID string) (int64, error) {
	var userID int64
	err := tx.QueryRowContext(ctx, `
SELECT id
FROM users
WHERE public_id = ? AND is_deleted = 0
FOR UPDATE`, actorUserID).Scan(&userID)
	return userID, err
}

func lockSpaceIdentity(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spaceID string,
) (int64, int64, error) {
	var userID int64
	var internalSpaceID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_deleted = 0
FOR UPDATE`, actorUserID, spaceID).Scan(&userID, &internalSpaceID)
	return userID, internalSpaceID, err
}

func mapSpaceDuplicate(err error) error {
	var mysqlErr *mysqldriver.MySQLError
	if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
		message := strings.ToLower(mysqlErr.Message)
		if strings.Contains(message, "uk_spaces_public_id") ||
			strings.Contains(message, "uk_spaces_one_active_per_user") {
			return ErrSpaceConflict
		}
		return ErrSpaceConflict
	}
	return err
}

func (r *MySQLRepository) ListCuratedContent(
	ctx context.Context,
	actorUserID string,
	spaceID string,
) ([]CuratedContent, error) {
	rows, err := r.db.QueryContext(
		ctx,
		`SELECT CAST(c.id AS CHAR),s.public_id,c.category,c.title,
		        COALESCE(c.summary,''),c.content,c.tags_json,c.sort_order,c.updated_at
		   FROM space_curated_content c
		   JOIN learning_spaces s ON s.id=c.space_id
		   JOIN users u ON u.id=s.user_id
		  WHERE u.public_id=? AND s.public_id=? AND s.is_deleted=0
		    AND c.is_enabled=1
		  ORDER BY c.sort_order ASC,c.id ASC`,
		actorUserID,
		spaceID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := make([]CuratedContent, 0)
	for rows.Next() {
		var item CuratedContent
		var tags []byte
		if err := rows.Scan(
			&item.ID,
			&item.SpaceID,
			&item.Category,
			&item.Title,
			&item.Summary,
			&item.Content,
			&tags,
			&item.SortOrder,
			&item.UpdatedAt,
		); err != nil {
			return nil, err
		}
		if len(tags) > 0 {
			if err := json.Unmarshal(tags, &item.Tags); err != nil {
				return nil, err
			}
		}
		items = append(items, item)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if len(items) > 0 {
		return items, nil
	}
	// FR-SPACE-06: non-custom spaces fall back to curated content from the same preset template.
	var templateType string
	if err := r.db.QueryRowContext(
		ctx,
		`SELECT s.template_type
		   FROM learning_spaces s
		   JOIN users u ON u.id=s.user_id
		  WHERE u.public_id=? AND s.public_id=? AND s.is_deleted=0`,
		actorUserID,
		spaceID,
	).Scan(&templateType); err != nil || templateType == "" || templateType == "自定义" {
		return items, nil
	}
	fallbackRows, err := r.db.QueryContext(
		ctx,
		`SELECT CAST(c.id AS CHAR),?,c.category,c.title,
		        COALESCE(c.summary,''),c.content,c.tags_json,c.sort_order,c.updated_at
		   FROM space_curated_content c
		   JOIN learning_spaces s ON s.id=c.space_id
		  WHERE s.template_type=? AND s.is_deleted=0 AND c.is_enabled=1
		  ORDER BY c.sort_order ASC,c.id ASC
		  LIMIT 100`,
		spaceID,
		templateType,
	)
	if err != nil {
		return nil, err
	}
	defer fallbackRows.Close()
	for fallbackRows.Next() {
		var item CuratedContent
		var tags []byte
		if err := fallbackRows.Scan(
			&item.ID,
			&item.SpaceID,
			&item.Category,
			&item.Title,
			&item.Summary,
			&item.Content,
			&tags,
			&item.SortOrder,
			&item.UpdatedAt,
		); err != nil {
			return nil, err
		}
		if len(tags) > 0 {
			if err := json.Unmarshal(tags, &item.Tags); err != nil {
				return nil, err
			}
		}
		items = append(items, item)
	}
	return items, fallbackRows.Err()
}

func nullableSpaceString(value string) any {
	if value == "" {
		return nil
	}
	return value
}

func nullableSpaceTime(value *time.Time) any {
	if value == nil {
		return nil
	}
	return *value
}

func cloneSpaceDate(value *time.Time) *time.Time {
	if value == nil {
		return nil
	}
	cloned := *value
	return &cloned
}

func validateRepoContext(ctx context.Context) error {
	if ctx == nil {
		return errors.New("nil context")
	}
	return ctx.Err()
}
