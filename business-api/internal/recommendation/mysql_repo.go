package recommendation

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 基于单库 MySQL cognora 实现推荐题的查询、删除与事务内上限淘汰。
type MySQLRepo struct {
	db  *database.DB
	clk cognorautil.Clock
}

// NewMySQLRepo 构造推荐题 MySQL 仓储。
func NewMySQLRepo(db *database.DB, clk cognorautil.Clock) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("recommendation database is required")
	}
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &MySQLRepo{db: db, clk: clk}, nil
}

type itemRow struct {
	PublicID          string    `db:"public_id"`
	GroupID           string    `db:"group_id"`
	UserPublicID      string    `db:"user_public_id"`
	SpacePublicID     string    `db:"space_public_id"`
	KnowledgeTag      string    `db:"knowledge_tag"`
	KnowledgeTagsJSON []byte    `db:"knowledge_tags_json"`
	Question          string    `db:"question"`
	AnswerText        string    `db:"answer_text"`
	Reason            string    `db:"reason"`
	Priority          int       `db:"priority"`
	Source            string    `db:"source"`
	CreatedAt         time.Time `db:"created_at"`
}

type insertRow struct {
	PublicID          string    `db:"public_id"`
	GroupID           string    `db:"group_id"`
	UserID            uint64    `db:"user_id"`
	SpaceID           uint64    `db:"space_id"`
	KnowledgeTag      string    `db:"knowledge_tag"`
	KnowledgeTagsJSON string    `db:"knowledge_tags_json"`
	Question          string    `db:"question"`
	AnswerText        string    `db:"answer_text"`
	Reason            string    `db:"reason"`
	Priority          int       `db:"priority"`
	Source            string    `db:"source"`
	CreatedAt         time.Time `db:"created_at"`
}

type ownerIDs struct {
	UserID  uint64 `db:"user_id"`
	SpaceID uint64 `db:"space_id"`
}

// List 按优先级倒序、创建时间倒序、ID 倒序查询指定空间内的推荐题。
func (r *MySQLRepo) List(ctx context.Context, userID, spaceID string, limit int) ([]Item, error) {
	if limit <= 0 || limit > KeepPerSpace {
		limit = KeepPerSpace
	}
	const query = `
SELECT r.public_id, r.group_id, u.public_id AS user_public_id,
       s.public_id AS space_public_id, r.knowledge_tag,
       r.knowledge_tags_json, r.question, r.answer_text,
       r.reason, r.priority, r.source, r.created_at
  FROM recommendations r
  JOIN users u ON u.id = r.user_id
  JOIN learning_spaces s ON s.id = r.space_id AND s.user_id = u.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND s.public_id = ? AND s.is_deleted = 0
 ORDER BY r.priority DESC, r.created_at DESC, r.id DESC
 LIMIT ?`

	var rows []itemRow
	if err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, query, userID, spaceID, limit); err != nil {
		return nil, fmt.Errorf("list recommendations: %w", err)
	}
	out := make([]Item, 0, len(rows))
	for _, row := range rows {
		item, err := row.toItem()
		if err != nil {
			return nil, err
		}
		out = append(out, item)
	}
	return out, nil
}

// Delete 删除归属于指定用户与学习空间的单条推荐题，不存在或跨归属时返回 ErrNotFound。
func (r *MySQLRepo) Delete(ctx context.Context, userID, spaceID, publicID string) error {
	const query = `
DELETE r FROM recommendations r
  JOIN users u ON u.id = r.user_id
  JOIN learning_spaces s ON s.id = r.space_id AND s.user_id = u.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND s.public_id = ? AND s.is_deleted = 0
   AND r.public_id = ?`

	res, err := r.db.Conn(ctx).ExecContext(ctx, query, userID, spaceID, publicID)
	if err != nil {
		return fmt.Errorf("delete recommendation: %w", err)
	}
	aff, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read delete affected rows: %w", err)
	}
	if aff == 0 {
		return ErrNotFound
	}
	return nil
}

// SaveBatch 在单个数据库事务内锁定目标空间、批量写入推荐题并按优先级与时间淘汰超限旧记录。
func (r *MySQLRepo) SaveBatch(
	ctx context.Context,
	userID, spaceID string,
	items []Item,
	capLimit int,
) ([]Item, error) {
	if len(items) == 0 {
		return []Item{}, nil
	}
	if capLimit <= 0 {
		capLimit = KeepPerSpace
	}

	now := r.clk.Now().UTC()
	saved := make([]Item, len(items))
	copy(saved, items)

	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		owner, err := lockSpaceOwner(txCtx, conn, userID, spaceID)
		if err != nil {
			return err
		}
		if err := insertItems(txCtx, conn, owner, saved, now); err != nil {
			return err
		}
		return evictOverflow(txCtx, conn, owner, capLimit)
	})
	if err != nil {
		return nil, err
	}
	for i := range saved {
		saved[i].CreatedAt = now
	}
	return saved, nil
}

func lockSpaceOwner(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID string,
) (ownerIDs, error) {
	const query = `
SELECT u.id AS user_id, s.id AS space_id
  FROM learning_spaces s
  JOIN users u ON u.id = s.user_id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND s.public_id = ? AND s.is_deleted = 0
   FOR UPDATE`

	var owner ownerIDs
	err := sqlx.GetContext(ctx, conn, &owner, query, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ownerIDs{}, ErrNotFound
	}
	if err != nil {
		return ownerIDs{}, fmt.Errorf("lock recommendation space: %w", err)
	}
	return owner, nil
}

func insertItems(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner ownerIDs,
	items []Item,
	now time.Time,
) error {
	const insertSQL = `
INSERT INTO recommendations (
    public_id, group_id, user_id, space_id,
    knowledge_tag, knowledge_tags_json, question,
    answer_text, reason, priority, source, created_at
) VALUES (
    :public_id, :group_id, :user_id, :space_id,
    :knowledge_tag, :knowledge_tags_json, :question,
    :answer_text, :reason, :priority, :source, :created_at
)`
	rows := make([]insertRow, 0, len(items))
	for _, it := range items {
		rawTags, err := json.Marshal(it.KnowledgeTags)
		if err != nil {
			return fmt.Errorf("marshal recommendation tags: %w", err)
		}
		rows = append(rows, insertRow{
			PublicID:          it.PublicID,
			GroupID:           it.GroupID,
			UserID:            owner.UserID,
			SpaceID:           owner.SpaceID,
			KnowledgeTag:      it.KnowledgeTag,
			KnowledgeTagsJSON: string(rawTags),
			Question:          it.Question,
			AnswerText:        it.AnswerText,
			Reason:            it.Reason,
			Priority:          it.Priority,
			Source:            string(it.Source),
			CreatedAt:         now,
		})
	}
	if _, err := sqlx.NamedExecContext(ctx, conn, insertSQL, rows); err != nil {
		return fmt.Errorf("batch insert recommendations: %w", err)
	}
	return nil
}

func evictOverflow(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner ownerIDs,
	capLimit int,
) error {
	const countSQL = `SELECT COUNT(id) FROM recommendations WHERE user_id = ? AND space_id = ?`
	var total int
	if err := sqlx.GetContext(ctx, conn, &total, countSQL, owner.UserID, owner.SpaceID); err != nil {
		return fmt.Errorf("count space recommendations: %w", err)
	}
	if total <= capLimit {
		return nil
	}

	overflow := total - capLimit
	const overflowSQL = `
SELECT id FROM recommendations
 WHERE user_id = ? AND space_id = ?
 ORDER BY priority ASC, created_at ASC, id ASC
 LIMIT ?`

	var ids []uint64
	err := sqlx.SelectContext(ctx, conn, &ids, overflowSQL, owner.UserID, owner.SpaceID, overflow)
	if err != nil {
		return fmt.Errorf("select overflow recommendations: %w", err)
	}
	if len(ids) == 0 {
		return nil
	}

	delSQL, args, err := sqlx.In(
		`DELETE FROM recommendations WHERE user_id = ? AND space_id = ? AND id IN (?)`,
		owner.UserID,
		owner.SpaceID,
		ids,
	)
	if err != nil {
		return fmt.Errorf("build eviction query: %w", err)
	}
	if _, err := conn.ExecContext(ctx, delSQL, args...); err != nil {
		return fmt.Errorf("evict overflow recommendations: %w", err)
	}
	return nil
}

func (r itemRow) toItem() (Item, error) {
	var tags []string
	if len(r.KnowledgeTagsJSON) > 0 {
		if err := json.Unmarshal(r.KnowledgeTagsJSON, &tags); err != nil {
			return Item{}, fmt.Errorf("decode recommendation tags: %w", err)
		}
	}
	if len(tags) == 0 && r.KnowledgeTag != "" {
		tags = []string{r.KnowledgeTag}
	}
	return Item{
		PublicID:      r.PublicID,
		GroupID:       r.GroupID,
		UserID:        r.UserPublicID,
		SpaceID:       r.SpacePublicID,
		KnowledgeTag:  r.KnowledgeTag,
		KnowledgeTags: tags,
		Question:      r.Question,
		AnswerText:    r.AnswerText,
		Reason:        r.Reason,
		Priority:      r.Priority,
		Source:        Source(r.Source),
		CreatedAt:     r.CreatedAt.UTC(),
	}, nil
}
