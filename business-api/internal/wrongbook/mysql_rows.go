package wrongbook

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"
)

type entryRow struct {
	PublicID       string         `db:"public_id"`
	UserPublicID   string         `db:"user_public_id"`
	SpacePublicID  string         `db:"space_public_id"`
	ItemID         string         `db:"item_id"`
	KnowledgeTag   string         `db:"knowledge_tag"`
	SourceType     string         `db:"source_type"`
	SourceRecordID string         `db:"source_record_id"`
	QuestionText   sql.NullString `db:"question_text"`
	WrongAnswer    sql.NullString `db:"wrong_answer"`
	CorrectAnswer  sql.NullString `db:"correct_answer"`
	Note           sql.NullString `db:"note"`
	Priority       int            `db:"priority"`
	ErrorCount     int            `db:"error_count"`
	IsDeleted      bool           `db:"is_deleted"`
	CreatedAt      time.Time      `db:"created_at"`
	UpdatedAt      time.Time      `db:"updated_at"`
}

type tagRow struct {
	UserPublicID string    `db:"user_public_id"`
	KnowledgeTag string    `db:"knowledge_tag"`
	MasteryLevel int       `db:"mastery_level"`
	WrongCount   int       `db:"wrong_count"`
	UpdatedAt    time.Time `db:"updated_at"`
}

func loadEntryByID(ctx context.Context, conn sqlx.ExtContext, id uint64) (Entry, error) {
	var row entryRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT w.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       w.item_id, w.knowledge_tag, w.source_type, w.source_record_id,
       w.question_text, w.wrong_answer, w.correct_answer, w.note,
       w.priority, w.error_count, w.is_deleted, w.created_at, w.updated_at
FROM wrong_book w
JOIN users u ON u.id = w.user_id
JOIN learning_spaces s ON s.id = w.space_id
WHERE w.id = ?`, id)
	if errors.Is(err, sql.ErrNoRows) {
		return Entry{}, ErrNotFound
	}
	if err != nil {
		return Entry{}, fmt.Errorf("load wrongbook item by id: %w", err)
	}
	return row.toEntry(), nil
}

func (r entryRow) toEntry() Entry {
	return Entry{
		PublicID:       r.PublicID,
		UserID:         r.UserPublicID,
		SpaceID:        r.SpacePublicID,
		ItemID:         r.ItemID,
		KnowledgeTag:   r.KnowledgeTag,
		Source:         Source(r.SourceType),
		SourceRecordID: r.SourceRecordID,
		QuestionText:   r.QuestionText.String,
		WrongAnswer:    r.WrongAnswer.String,
		CorrectAnswer:  r.CorrectAnswer.String,
		Note:           r.Note.String,
		Priority:       r.Priority,
		ErrorCount:     r.ErrorCount,
		IsDeleted:      r.IsDeleted,
		CreatedAt:      r.CreatedAt.UTC(),
		UpdatedAt:      r.UpdatedAt.UTC(),
	}
}
