package recite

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

const articleSelect = `
SELECT
    a.public_id, u.public_id, s.public_id, a.title, a.content,
    a.source_type, a.source_material_id, a.source_section_id,
    a.is_builtin, a.is_deleted, a.created_at, a.updated_at
FROM recite_articles AS a
JOIN users AS u ON u.id = a.user_id
JOIN learning_spaces AS s ON s.id = a.space_id AND s.user_id = a.user_id`

const recordSelect = `
SELECT
    r.public_id, u.public_id, s.public_id, a.public_id, r.check_session_id,
    r.idempotency_key_hash, r.request_hash, r.article_title, r.target_text,
    r.asr_text, r.normalized_asr_text, r.asr_confidence, r.accuracy,
    r.missing_words_json, r.wrong_words_json, r.low_confidence_words_json,
    r.suggestion, r.low_accuracy, r.comparison_version, r.suggestion_source,
    r.created_at
FROM recite_records AS r
JOIN users AS u ON u.id = r.user_id
JOIN learning_spaces AS s ON s.id = r.space_id AND s.user_id = r.user_id
JOIN recite_articles AS a ON a.id = r.article_id AND a.user_id = r.user_id AND a.space_id = r.space_id`

// MySQLRepository persists recite articles and confirmed records in business_db.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a MySQL-backed recite repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("recite database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error) {
	if err := validateRepoContext(ctx); err != nil {
		return "", err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return "", err
	}
	var spaceID string
	err = r.db.QueryRowContext(ctx, `
SELECT s.public_id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.is_active = 1 AND s.is_deleted = 0`, actor).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	if err != nil {
		return "", fmt.Errorf("resolve recite active space: %w", err)
	}
	return spaceID, nil
}

func (r *MySQLRepository) ListArticles(
	ctx context.Context,
	actorUserID, spaceID string,
	offset, limit int,
) ([]Article, error) {
	if err := validateRepoContext(ctx); err != nil {
		return nil, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return nil, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return nil, err
	}
	if offset < 0 || limit < 1 {
		return nil, ErrInvalidInput
	}
	rows, err := r.db.QueryContext(ctx, articleSelect+`
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND a.is_deleted = 0
ORDER BY a.updated_at DESC, a.id DESC
LIMIT ? OFFSET ?`, actor, space, limit, offset)
	if err != nil {
		return nil, fmt.Errorf("list recite articles: %w", err)
	}
	defer rows.Close()
	return scanArticles(rows)
}

func (r *MySQLRepository) GetArticle(
	ctx context.Context,
	actorUserID, spaceID, articlePublicID string,
) (Article, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Article{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Article{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Article{}, err
	}
	publicID, err := normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return Article{}, err
	}
	article, err := scanArticle(r.db.QueryRowContext(ctx, articleSelect+`
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND a.public_id = ? AND a.is_deleted = 0`, actor, space, publicID))
	if errors.Is(err, sql.ErrNoRows) {
		return Article{}, ErrArticleNotFound
	}
	if err != nil {
		return Article{}, fmt.Errorf("get recite article: %w", err)
	}
	return article, nil
}

func (r *MySQLRepository) CreateArticle(
	ctx context.Context,
	actorUserID, spaceID string,
	article Article,
) (Article, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Article{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Article{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Article{}, err
	}
	if article.UserID != actor || article.SpaceID != space || !validPublicID(article.PublicID) {
		return Article{}, ErrArticleNotFound
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Article{}, fmt.Errorf("begin create recite article transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, err := lockReciteActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return Article{}, ErrNoActiveSpace
	}
	if err != nil {
		return Article{}, err
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_articles
    (public_id, user_id, space_id, title, content, source_type,
     source_material_id, source_section_id, is_builtin, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, NULLIF(?, ''), NULLIF(?, ''), ?, ?, ?)`,
		article.PublicID, userID, internalSpaceID, article.Title, article.Content,
		string(article.SourceType), article.SourceMaterialID, article.SourceSectionID,
		article.IsBuiltin, article.CreatedAt, article.UpdatedAt,
	)
	if err != nil {
		return Article{}, mapArticleDuplicate(err)
	}
	if err := tx.Commit(); err != nil {
		return Article{}, fmt.Errorf("commit create recite article transaction: %w", err)
	}
	return cloneArticle(article), nil
}

func (r *MySQLRepository) UpdateArticle(
	ctx context.Context,
	actorUserID, spaceID string,
	article Article,
) (Article, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Article{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Article{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Article{}, err
	}
	if article.UserID != actor || article.SpaceID != space || !validPublicID(article.PublicID) {
		return Article{}, ErrArticleNotFound
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Article{}, fmt.Errorf("begin update recite article transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, internalArticleID, err := lockReciteArticleIdentity(
		ctx, tx, actor, space, article.PublicID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Article{}, ErrArticleNotFound
	}
	if err != nil {
		return Article{}, err
	}
	result, err := tx.ExecContext(ctx, `
UPDATE recite_articles
SET title = ?, content = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND is_deleted = 0 AND is_builtin = 0`,
		article.Title, article.Content, article.UpdatedAt,
		userID, internalSpaceID, internalArticleID,
	)
	if err != nil {
		return Article{}, fmt.Errorf("update recite article: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return Article{}, fmt.Errorf("read updated recite article rows: %w", err)
	}
	if affected == 0 {
		return Article{}, ErrArticleNotFound
	}
	if err := tx.Commit(); err != nil {
		return Article{}, fmt.Errorf("commit update recite article transaction: %w", err)
	}
	return cloneArticle(article), nil
}

func (r *MySQLRepository) SoftDeleteArticle(
	ctx context.Context,
	actorUserID, spaceID, articlePublicID string,
	deletedAt time.Time,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return err
	}
	publicID, err := normalizePublicID(articlePublicID, ErrInvalidArticleID)
	if err != nil {
		return err
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin delete recite article transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, internalArticleID, err := lockReciteArticleIdentity(ctx, tx, actor, space, publicID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrArticleNotFound
	}
	if err != nil {
		return err
	}
	result, err := tx.ExecContext(ctx, `
UPDATE recite_articles
SET is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND is_deleted = 0 AND is_builtin = 0`,
		deletedAt, deletedAt, userID, internalSpaceID, internalArticleID,
	)
	if err != nil {
		return fmt.Errorf("soft delete recite article: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("read deleted recite article rows: %w", err)
	}
	if affected == 0 {
		return ErrArticleNotFound
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit delete recite article transaction: %w", err)
	}
	return nil
}

func (r *MySQLRepository) CreateRecordIdempotent(
	ctx context.Context,
	actorUserID, spaceID string,
	record Record,
) (Record, bool, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Record{}, false, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Record{}, false, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Record{}, false, err
	}
	if record.UserID != actor || record.SpaceID != space ||
		!validPublicID(record.PublicID) || !validPublicID(record.SessionID) ||
		!validPublicID(record.ArticlePublicID) {
		return Record{}, false, ErrInvalidInput
	}
	if !validSHA256Hex(record.IdempotencyKeyHash) || !validSHA256Hex(record.RequestHash) {
		return Record{}, false, ErrInvalidIdempotencyKey
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Record{}, false, fmt.Errorf("begin recite record transaction: %w", err)
	}
	rollback := true
	defer func() {
		if rollback {
			_ = tx.Rollback()
		}
	}()

	userID, internalSpaceID, err := lockReciteActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return Record{}, false, ErrNoActiveSpace
	}
	if err != nil {
		return Record{}, false, err
	}

	existing, findErr := scanRecord(tx.QueryRowContext(ctx, recordSelect+`
WHERE r.user_id = ? AND r.space_id = ? AND r.idempotency_key_hash = ?
FOR UPDATE`, userID, internalSpaceID, record.IdempotencyKeyHash))
	if findErr == nil {
		if existing.SessionID != record.SessionID || existing.RequestHash != record.RequestHash {
			return Record{}, false, ErrIdempotencyConflict
		}
		return existing, true, nil
	}
	if !errors.Is(findErr, sql.ErrNoRows) {
		return Record{}, false, fmt.Errorf("find existing recite record: %w", findErr)
	}

	_, internalArticleID, err := lockReciteArticleByInternalSpace(
		ctx, tx, actor, space, record.ArticlePublicID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Record{}, false, ErrArticleNotFound
	}
	if err != nil {
		return Record{}, false, err
	}

	missingJSON, err := marshalWords(record.MissingWords)
	if err != nil {
		return Record{}, false, err
	}
	wrongJSON, err := marshalWords(record.WrongWords)
	if err != nil {
		return Record{}, false, err
	}
	lowConfidenceJSON, err := marshalWords(record.LowConfidenceWords)
	if err != nil {
		return Record{}, false, err
	}
	var asrConfidence any
	if record.ASRConfidence != nil {
		asrConfidence = *record.ASRConfidence
	}
	_, err = tx.ExecContext(ctx, `
INSERT INTO recite_records
    (public_id, user_id, space_id, article_id, check_session_id,
     idempotency_key_hash, request_hash, article_title, target_text,
     asr_text, normalized_asr_text, asr_confidence, accuracy,
     missing_words_json, wrong_words_json, low_confidence_words_json,
     suggestion, low_accuracy, comparison_version, suggestion_source, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		record.PublicID, userID, internalSpaceID, internalArticleID, record.SessionID,
		record.IdempotencyKeyHash, record.RequestHash, record.ArticleTitle,
		record.TargetText, record.ASRText, record.NormalizedASRText, asrConfidence,
		record.Accuracy, missingJSON, wrongJSON, lowConfidenceJSON,
		record.Suggestion, record.LowAccuracy, record.ComparisonVersion,
		string(record.SuggestionSource), record.CreatedAt,
	)
	if err != nil {
		if !isMySQLDuplicate(err) {
			return Record{}, false, fmt.Errorf("insert recite record: %w", err)
		}
		if rollbackErr := tx.Rollback(); rollbackErr != nil {
			return Record{}, false, fmt.Errorf("rollback duplicate recite record: %w", rollbackErr)
		}
		rollback = false
		existing, lookupErr := r.recordByIdempotency(ctx, actor, space, record.IdempotencyKeyHash)
		if lookupErr != nil {
			return Record{}, false, ErrRecordConflict
		}
		if existing.SessionID != record.SessionID || existing.RequestHash != record.RequestHash {
			return Record{}, false, ErrIdempotencyConflict
		}
		return existing, true, nil
	}
	if err := tx.Commit(); err != nil {
		rollback = false
		return Record{}, false, fmt.Errorf("commit recite record transaction: %w", err)
	}
	rollback = false
	return cloneRecord(record), false, nil
}

func (r *MySQLRepository) recordByIdempotency(
	ctx context.Context,
	actor, space, keyHash string,
) (Record, error) {
	return scanRecord(r.db.QueryRowContext(ctx, recordSelect+`
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND r.idempotency_key_hash = ?`, actor, space, keyHash))
}

type rowScanner interface {
	Scan(dest ...any) error
}

func scanArticle(scanner rowScanner) (Article, error) {
	var (
		article    Article
		source     string
		materialID sql.NullString
		sectionID  sql.NullString
	)
	err := scanner.Scan(
		&article.PublicID, &article.UserID, &article.SpaceID, &article.Title,
		&article.Content, &source, &materialID, &sectionID, &article.IsBuiltin,
		&article.IsDeleted, &article.CreatedAt, &article.UpdatedAt,
	)
	if err != nil {
		return Article{}, err
	}
	article.SourceType = ArticleSource(source)
	article.SourceMaterialID = nullString(materialID)
	article.SourceSectionID = nullString(sectionID)
	return article, nil
}

func scanArticles(rows *sql.Rows) ([]Article, error) {
	result := make([]Article, 0)
	for rows.Next() {
		article, err := scanArticle(rows)
		if err != nil {
			return nil, fmt.Errorf("scan recite article: %w", err)
		}
		result = append(result, article)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate recite articles: %w", err)
	}
	return result, nil
}

func scanRecord(scanner rowScanner) (Record, error) {
	var (
		record            Record
		suggestionSource  string
		missingJSON       []byte
		wrongJSON         []byte
		lowConfidenceJSON []byte
		confidence        sql.NullFloat64
	)
	err := scanner.Scan(
		&record.PublicID, &record.UserID, &record.SpaceID, &record.ArticlePublicID,
		&record.SessionID, &record.IdempotencyKeyHash, &record.RequestHash,
		&record.ArticleTitle, &record.TargetText, &record.ASRText,
		&record.NormalizedASRText, &confidence, &record.Accuracy,
		&missingJSON, &wrongJSON, &lowConfidenceJSON, &record.Suggestion,
		&record.LowAccuracy, &record.ComparisonVersion, &suggestionSource,
		&record.CreatedAt,
	)
	if err != nil {
		return Record{}, err
	}
	record.SuggestionSource = SuggestionSource(suggestionSource)
	if confidence.Valid {
		value := confidence.Float64
		record.ASRConfidence = &value
	}
	if err := json.Unmarshal(missingJSON, &record.MissingWords); err != nil {
		return Record{}, fmt.Errorf("decode recite missing words: %w", err)
	}
	if err := json.Unmarshal(wrongJSON, &record.WrongWords); err != nil {
		return Record{}, fmt.Errorf("decode recite wrong words: %w", err)
	}
	if err := json.Unmarshal(lowConfidenceJSON, &record.LowConfidenceWords); err != nil {
		return Record{}, fmt.Errorf("decode recite low-confidence words: %w", err)
	}
	return record, nil
}

func lockReciteActiveSpace(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID string,
) (int64, int64, error) {
	var userID int64
	var spaceID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
FOR UPDATE`, actorUserID, spacePublicID).Scan(&userID, &spaceID)
	return userID, spaceID, err
}

func lockReciteArticleIdentity(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID, articlePublicID string,
) (int64, int64, int64, error) {
	var userID int64
	var spaceID int64
	var articleID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id, a.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN recite_articles AS a ON a.user_id = u.id AND a.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND a.public_id = ? AND a.is_deleted = 0 AND a.is_builtin = 0
FOR UPDATE`, actorUserID, spacePublicID, articlePublicID).Scan(&userID, &spaceID, &articleID)
	return userID, spaceID, articleID, err
}

func lockReciteArticleByInternalSpace(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID, articlePublicID string,
) (int64, int64, error) {
	var userID int64
	var articleID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, a.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN recite_articles AS a ON a.user_id = u.id AND a.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND a.public_id = ? AND a.is_deleted = 0
FOR UPDATE`, actorUserID, spacePublicID, articlePublicID).Scan(&userID, &articleID)
	return userID, articleID, err
}

func marshalWords(values []string) ([]byte, error) {
	if values == nil {
		values = []string{}
	}
	encoded, err := json.Marshal(values)
	if err != nil {
		return nil, fmt.Errorf("encode recite words: %w", err)
	}
	return encoded, nil
}

func nullString(value sql.NullString) string {
	if !value.Valid {
		return ""
	}
	return value.String
}

func normalizeSpaceID(value string) (string, error) {
	value = strings.TrimSpace(value)
	if value == "" {
		return "", ErrInvalidSpaceID
	}
	return value, nil
}

func mapArticleDuplicate(err error) error {
	if isMySQLDuplicate(err) {
		return ErrArticleConflict
	}
	return err
}

func isMySQLDuplicate(err error) bool {
	var mysqlErr *mysqldriver.MySQLError
	return errors.As(err, &mysqlErr) && mysqlErr.Number == 1062
}

func validSHA256Hex(value string) bool {
	if len(value) != 64 {
		return false
	}
	for _, r := range value {
		if (r < '0' || r > '9') && (r < 'a' || r > 'f') {
			return false
		}
	}
	return true
}

func validateRepoContext(ctx context.Context) error {
	if ctx == nil {
		return errors.New("nil context")
	}
	return ctx.Err()
}
