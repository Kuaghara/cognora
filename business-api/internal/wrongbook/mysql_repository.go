package wrongbook

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"

	mysqldriver "github.com/go-sql-driver/mysql"
)

var _ Repository = (*MySQLRepository)(nil)

type MySQLRepository struct{ db *sql.DB }

func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("wrong-book database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ResolveActiveSpaceID(ctx context.Context, actor string) (string, error) {
	var spaceID string
	err := r.db.QueryRowContext(ctx, `SELECT s.public_id FROM learning_spaces s JOIN users u ON u.id=s.user_id WHERE u.public_id=? AND s.is_active=1 AND s.is_deleted=0`, actor).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	if err != nil {
		return "", fmt.Errorf("resolve active space: %w", err)
	}
	return spaceID, nil
}

func (r *MySQLRepository) AddOrIncrement(ctx context.Context, actor, spaceID string, item Entry) (Entry, error) {
	const maxPlaceholderAttempts = 3
	for attempt := 0; attempt < maxPlaceholderAttempts; attempt++ {
		created, err := r.addOrIncrementOnce(ctx, actor, spaceID, item)
		if err == nil {
			return created, nil
		}
		if !errors.Is(err, ErrPublicIDCollision) {
			return Entry{}, err
		}
	}
	return Entry{}, fmt.Errorf("%w: public ID placeholder collision", ErrConflict)
}

func (r *MySQLRepository) addOrIncrementOnce(
	ctx context.Context,
	actor,
	spaceID string,
	item Entry,
) (Entry, error) {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Entry{}, fmt.Errorf("begin wrong-book transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var userID uint64
	var internalSpaceID uint64
	if err := tx.QueryRowContext(ctx, `SELECT u.id,s.id FROM users u JOIN learning_spaces s ON s.user_id=u.id WHERE u.public_id=? AND s.public_id=? AND s.is_active=1 AND s.is_deleted=0 FOR UPDATE`, actor, spaceID).Scan(&userID, &internalSpaceID); err != nil {
		return Entry{}, mapWrongNoRows(err)
	}
	if userID > wrongBookPublicIDSegmentMax {
		return Entry{}, ErrPublicIDRange
	}

	var wrongID uint64
	var currentPublicID string
	err = tx.QueryRowContext(
		ctx,
		`SELECT id,public_id FROM wrong_book WHERE user_id=? AND item_id=? FOR UPDATE`,
		userID,
		item.ItemID,
	).Scan(&wrongID, &currentPublicID)
	switch {
	case err == nil:
		if _, err := tx.ExecContext(ctx, `UPDATE wrong_book
SET knowledge_tag=?,source_type=?,source_record_id=?,question_text=?,wrong_answer=?,correct_answer=?,note=?,priority=?,error_count=error_count+1,is_deleted=0,deleted_at=NULL,updated_at=CURRENT_TIMESTAMP(6)
WHERE id=?`,
			item.KnowledgeTag,
			string(item.Source),
			item.SourceRecordID,
			item.QuestionText,
			item.WrongAnswer,
			item.CorrectAnswer,
			item.Note,
			item.Priority,
			wrongID,
		); err != nil {
			return Entry{}, fmt.Errorf("update wrong-book: %w", err)
		}
	case errors.Is(err, sql.ErrNoRows):
		placeholder, placeholderErr := newPublicIDPlaceholder()
		if placeholderErr != nil {
			return Entry{}, placeholderErr
		}
		result, insertErr := tx.ExecContext(ctx, `INSERT INTO wrong_book (public_id,user_id,space_id,item_id,knowledge_tag,source_type,source_record_id,question_text,wrong_answer,correct_answer,note,priority,error_count)
VALUES (?,?,?,?,?,?,?,?,?,?,?,?,1)`,
			placeholder,
			userID,
			internalSpaceID,
			item.ItemID,
			item.KnowledgeTag,
			string(item.Source),
			item.SourceRecordID,
			item.QuestionText,
			item.WrongAnswer,
			item.CorrectAnswer,
			item.Note,
			item.Priority,
		)
		if isDuplicateKey(insertErr) {
			return Entry{}, ErrPublicIDCollision
		}
		if insertErr != nil {
			return Entry{}, fmt.Errorf("insert wrong-book: %w", insertErr)
		}
		lastID, lastIDErr := result.LastInsertId()
		if lastIDErr != nil {
			return Entry{}, fmt.Errorf("read wrong-book insert ID: %w", lastIDErr)
		}
		if lastID <= 0 {
			return Entry{}, errors.New("wrong-book insert returned an invalid ID")
		}
		wrongID = uint64(lastID)
	default:
		return Entry{}, fmt.Errorf("lock wrong-book item: %w", err)
	}

	derivedPublicID, err := newPublicID(userID, wrongID)
	if err != nil {
		return Entry{}, err
	}
	if currentPublicID != derivedPublicID {
		if _, err := tx.ExecContext(ctx, `UPDATE wrong_book SET public_id=? WHERE id=?`, derivedPublicID, wrongID); err != nil {
			if isDuplicateKey(err) {
				return Entry{}, fmt.Errorf("%w: derived public ID", ErrConflict)
			}
			return Entry{}, fmt.Errorf("set wrong-book public ID: %w", err)
		}
	}

	if _, err := tx.ExecContext(ctx, `INSERT INTO knowledge_tags (user_id,knowledge_tag,wrong_count)
VALUES (?,?,1)
ON DUPLICATE KEY UPDATE wrong_count=wrong_count+1,updated_at=CURRENT_TIMESTAMP(6)`,
		userID, item.KnowledgeTag); err != nil {
		return Entry{}, fmt.Errorf("upsert knowledge tag: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return Entry{}, fmt.Errorf("commit wrong-book: %w", err)
	}
	return r.GetByItem(ctx, actor, spaceID, item.ItemID)
}

func isDuplicateKey(err error) bool {
	if err == nil {
		return false
	}
	var mysqlErr *mysqldriver.MySQLError
	return errors.As(err, &mysqlErr) && mysqlErr.Number == 1062
}

func mapWrongNoRows(err error) error {
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNoActiveSpace
	}
	return err
}

func (r *MySQLRepository) GetByItem(ctx context.Context, actor, spaceID, itemID string) (Entry, error) {
	row := r.db.QueryRowContext(ctx, `SELECT w.public_id,u.public_id,s.public_id,w.item_id,w.knowledge_tag,w.source_type,w.source_record_id,w.question_text,w.wrong_answer,w.correct_answer,w.note,w.priority,w.error_count,w.is_deleted,w.created_at,w.updated_at
FROM wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id
WHERE u.public_id=? AND s.public_id=? AND w.item_id=? AND w.is_deleted=0`, actor, spaceID, itemID)
	item, err := scanEntry(row)
	if errors.Is(err, sql.ErrNoRows) {
		return Entry{}, ErrNotFound
	}
	return item, err
}

func (r *MySQLRepository) List(ctx context.Context, actor, spaceID string, options ListOptions) ([]Entry, error) {
	where := `WHERE u.public_id=? AND s.public_id=? AND w.is_deleted=0`
	args := []any{actor, spaceID}
	if strings.TrimSpace(options.Tag) != "" {
		where += ` AND w.knowledge_tag=?`
		args = append(args, options.Tag)
	}
	args = append(args, options.Limit+1, options.Offset)
	rows, err := r.db.QueryContext(ctx, `SELECT w.public_id,u.public_id,s.public_id,w.item_id,w.knowledge_tag,w.source_type,w.source_record_id,w.question_text,w.wrong_answer,w.correct_answer,w.note,w.priority,w.error_count,w.is_deleted,w.created_at,w.updated_at
FROM wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id `+where+`
ORDER BY w.priority DESC,w.updated_at DESC,w.id DESC LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var result []Entry
	for rows.Next() {
		item, scanErr := scanEntry(rows)
		if scanErr != nil {
			return nil, scanErr
		}
		result = append(result, item)
	}
	return result, rows.Err()
}

func (r *MySQLRepository) Get(ctx context.Context, actor, spaceID, publicID string) (Entry, error) {
	row := r.db.QueryRowContext(ctx, `SELECT w.public_id,u.public_id,s.public_id,w.item_id,w.knowledge_tag,w.source_type,w.source_record_id,w.question_text,w.wrong_answer,w.correct_answer,w.note,w.priority,w.error_count,w.is_deleted,w.created_at,w.updated_at
FROM wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id
WHERE u.public_id=? AND s.public_id=? AND w.public_id=? AND w.is_deleted=0`, actor, spaceID, publicID)
	item, err := scanEntry(row)
	if errors.Is(err, sql.ErrNoRows) {
		return Entry{}, ErrNotFound
	}
	return item, err
}

func (r *MySQLRepository) Update(ctx context.Context, actor, spaceID string, item Entry) (Entry, error) {
	result, err := r.db.ExecContext(ctx, `UPDATE wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id
SET w.knowledge_tag=?,w.priority=?,w.note=?,w.updated_at=CURRENT_TIMESTAMP(6)
WHERE u.public_id=? AND s.public_id=? AND w.public_id=? AND w.is_deleted=0`,
		item.KnowledgeTag, item.Priority, item.Note, actor, spaceID, item.PublicID)
	if err != nil {
		return Entry{}, err
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return Entry{}, err
	}
	if affected == 0 {
		return Entry{}, ErrNotFound
	}
	return r.Get(ctx, actor, spaceID, item.PublicID)
}

func (r *MySQLRepository) SoftDelete(ctx context.Context, actor, spaceID, publicID string) error {
	result, err := r.db.ExecContext(ctx, `UPDATE wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id
SET w.is_deleted=1,w.deleted_at=CURRENT_TIMESTAMP(6)
WHERE u.public_id=? AND s.public_id=? AND w.public_id=? AND w.is_deleted=0`, actor, spaceID, publicID)
	if err != nil {
		return err
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return err
	}
	if affected == 0 {
		return ErrNotFound
	}
	return nil
}

func (r *MySQLRepository) CorrectQuestionBySource(
	ctx context.Context,
	actor,
	spaceID,
	sourceRecordID,
	correctedText string,
) (bool, error) {
	result, err := r.db.ExecContext(ctx, `UPDATE wrong_book w JOIN users u ON u.id=w.user_id JOIN learning_spaces s ON s.id=w.space_id
SET w.question_text=?,w.updated_at=CURRENT_TIMESTAMP(6)
WHERE u.public_id=? AND s.public_id=? AND w.source_record_id=? AND w.is_deleted=0`,
		correctedText, actor, spaceID, sourceRecordID)
	if err != nil {
		return false, err
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, err
	}
	return affected > 0, nil
}

func (r *MySQLRepository) ListKnowledgeTags(ctx context.Context, actor string) ([]KnowledgeTag, error) {
	rows, err := r.db.QueryContext(ctx, `SELECT u.public_id,k.knowledge_tag,k.mastery_level,k.wrong_count,k.updated_at FROM knowledge_tags k JOIN users u ON u.id=k.user_id WHERE u.public_id=? ORDER BY k.updated_at DESC,k.id DESC`, actor)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var result []KnowledgeTag
	for rows.Next() {
		var item KnowledgeTag
		if err := rows.Scan(&item.UserID, &item.KnowledgeTag, &item.MasteryLevel, &item.WrongCount, &item.UpdatedAt); err != nil {
			return nil, err
		}
		result = append(result, item)
	}
	return result, rows.Err()
}

func (r *MySQLRepository) UpsertKnowledgeTag(ctx context.Context, actor, tag string, wrongDelta int) error {
	_, err := r.db.ExecContext(ctx, `INSERT INTO knowledge_tags (user_id,knowledge_tag,wrong_count)
SELECT id,?,? FROM users WHERE public_id=?
ON DUPLICATE KEY UPDATE wrong_count=wrong_count+VALUES(wrong_count),updated_at=CURRENT_TIMESTAMP(6)`,
		tag, wrongDelta, actor)
	return err
}

func scanEntry(scanner interface{ Scan(...any) error }) (Entry, error) {
	var item Entry
	var source string
	var questionText, wrongAnswer, correctAnswer, note sql.NullString
	err := scanner.Scan(&item.PublicID, &item.UserID, &item.SpaceID, &item.ItemID, &item.KnowledgeTag,
		&source, &item.SourceRecordID, &questionText, &wrongAnswer, &correctAnswer, &note,
		&item.Priority, &item.ErrorCount, &item.IsDeleted, &item.CreatedAt, &item.UpdatedAt)
	if err != nil {
		return Entry{}, err
	}
	item.Source = Source(source)
	item.QuestionText = questionText.String
	item.WrongAnswer = wrongAnswer.String
	item.CorrectAnswer = correctAnswer.String
	item.Note = note.String
	return item, nil
}
