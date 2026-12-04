package recite

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 基于单库 cognora 的 sqlx 连接实现背诵文章与检查会话存储。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造背诵领域 MySQL 仓储。
func NewMySQLRepo(db *database.DB) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("recite database is required")
	}
	return &MySQLRepo{db: db}, nil
}

// ListArticles 分页查询当前空间下未软删除的背诵文章（按 updated_at DESC, id DESC 稳定排序）。
func (r *MySQLRepo) ListArticles(
	ctx context.Context,
	userID, spaceID string,
	limit, offset int,
) ([]Article, int64, error) {
	conn := r.db.Conn(ctx)
	var total int64
	if err := sqlx.GetContext(ctx, conn, &total, `
SELECT COUNT(1)
FROM recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
WHERE u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0`, userID, spaceID); err != nil {
		return nil, 0, fmt.Errorf("count recite articles: %w", err)
	}
	if total == 0 {
		return []Article{}, 0, nil
	}
	var rows []articleRow
	if err := sqlx.SelectContext(ctx, conn, &rows, `
SELECT a.id, a.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       a.title, a.content, a.source_type, a.source_material_id, a.source_section_id,
       a.is_builtin, a.is_deleted, a.created_at, a.updated_at
FROM recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
WHERE u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0
ORDER BY a.updated_at DESC, a.id DESC
LIMIT ? OFFSET ?`, userID, spaceID, limit, offset); err != nil {
		return nil, 0, fmt.Errorf("list recite articles: %w", err)
	}
	items := make([]Article, 0, len(rows))
	for _, row := range rows {
		items = append(items, row.toArticle())
	}
	return items, total, nil
}

// GetArticle 按用户与空间查询单篇未删除的背诵文章。
func (r *MySQLRepo) GetArticle(
	ctx context.Context,
	userID, spaceID, publicID string,
) (Article, error) {
	conn := r.db.Conn(ctx)
	var row articleRow
	err := sqlx.GetContext(ctx, conn, &row, `
SELECT a.id, a.public_id, u.public_id AS user_public_id, s.public_id AS space_public_id,
       a.title, a.content, a.source_type, a.source_material_id, a.source_section_id,
       a.is_builtin, a.is_deleted, a.created_at, a.updated_at
FROM recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
WHERE a.public_id = ? AND u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0`,
		publicID, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return Article{}, ErrNotFound
	}
	if err != nil {
		return Article{}, fmt.Errorf("get recite article: %w", err)
	}
	return row.toArticle(), nil
}

// CreateArticle 在当前激活空间内新建背诵文章。
func (r *MySQLRepo) CreateArticle(ctx context.Context, art Article) (Article, error) {
	var created Article
	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		owner, err := resolveOwner(txCtx, conn, art.UserID, art.SpaceID)
		if err != nil {
			return err
		}
		if _, err := conn.ExecContext(txCtx, `
INSERT INTO recite_articles (
	public_id, user_id, space_id, title, content,
	source_type, source_material_id, source_section_id, is_builtin
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
			art.PublicID, owner.UserID, owner.SpaceID, art.Title, art.Content,
			string(art.SourceType), nullableStr(art.SourceMaterialID),
			nullableStr(art.SourceSectionID), art.IsBuiltin,
		); err != nil {
			return mapDBErr(err, "insert recite article")
		}
		loaded, err := r.GetArticle(txCtx, art.UserID, art.SpaceID, art.PublicID)
		if err != nil {
			return err
		}
		created = loaded
		return nil
	})
	return created, err
}

// UpdateArticle 更新背诵文章的标题与正文。
func (r *MySQLRepo) UpdateArticle(ctx context.Context, art Article) (Article, error) {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
SET a.title = ?, a.content = ?, a.updated_at = CURRENT_TIMESTAMP(6)
WHERE a.public_id = ? AND u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0`,
		art.Title, art.Content, art.PublicID, art.UserID, art.SpaceID)
	if err != nil {
		return Article{}, fmt.Errorf("update recite article: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return Article{}, fmt.Errorf("read updated article rows: %w", err)
	}
	if affected == 0 {
		return Article{}, ErrNotFound
	}
	return r.GetArticle(ctx, art.UserID, art.SpaceID, art.PublicID)
}

// SoftDeleteArticle 软删除背诵文章，保留历史 recite_records 外键引用不受影响。
func (r *MySQLRepo) SoftDeleteArticle(
	ctx context.Context,
	userID, spaceID, publicID string,
	now time.Time,
) error {
	conn := r.db.Conn(ctx)
	res, err := conn.ExecContext(ctx, `
UPDATE recite_articles a
JOIN users u ON u.id = a.user_id
JOIN learning_spaces s ON s.id = a.space_id
SET a.is_deleted = 1, a.deleted_at = ?, a.updated_at = CURRENT_TIMESTAMP(6)
WHERE a.public_id = ? AND u.public_id = ? AND s.public_id = ? AND a.is_deleted = 0`,
		now.UTC(), publicID, userID, spaceID)
	if err != nil {
		return fmt.Errorf("soft delete recite article: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read deleted article rows: %w", err)
	}
	if affected == 0 {
		return ErrNotFound
	}
	return nil
}
