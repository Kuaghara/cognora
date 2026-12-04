package reading

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 基于单库 MySQL cognora 实现只读资料、分段锚点与阅读进度的查询和 upsert。
type MySQLRepo struct {
	db  *database.DB
	clk cognorautil.Clock
}

// NewMySQLRepo 构造阅读模块 MySQL 仓储。
func NewMySQLRepo(db *database.DB, clk cognorautil.Clock) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("reading database is required")
	}
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &MySQLRepo{db: db, clk: clk}, nil
}

type ownerIDs struct {
	UserID  uint64 `db:"user_id"`
	SpaceID uint64 `db:"space_id"`
}

type materialRow struct {
	ID              uint64    `db:"id"`
	PublicID        string    `db:"public_id"`
	Title           string    `db:"title"`
	Summary         string    `db:"summary"`
	SourceType      string    `db:"source_type"`
	ParseStatus     string    `db:"parse_status"`
	Version         int       `db:"version"`
	ProgressPercent float64   `db:"progress_percent"`
	UpdatedAt       time.Time `db:"updated_at"`
}

type sectionRow struct {
	PublicID string `db:"public_id"`
	Index    int    `db:"section_index"`
	PageNo   int    `db:"page_no"`
	Title    string `db:"title"`
	Text     string `db:"text"`
	Anchor   string `db:"anchor"`
}

type progressRow struct {
	SectionPublicID sql.NullString `db:"section_public_id"`
	Anchor          sql.NullString `db:"anchor"`
	Percent         float64        `db:"percent"`
	UpdatedAt       time.Time      `db:"updated_at"`
}

type progressTarget struct {
	UserID     uint64 `db:"user_id"`
	MaterialID uint64 `db:"material_id"`
	SectionID  uint64 `db:"section_id"`
}

// ListPage 分页查询指定用户与学习空间下的物化阅读资料（按更新时间与 ID 稳定倒序）。
func (r *MySQLRepo) ListPage(
	ctx context.Context,
	userID, spaceID string,
	page, size int,
) (cognorautil.Page[Material], error) {
	p, s, offset := cognorautil.NormalizePage(page, size, MaxPageSize)
	conn := r.db.Conn(ctx)

	const countSQL = `
SELECT COUNT(m.id)
  FROM reading_materials m
  JOIN users u ON u.id = m.user_id
  JOIN learning_spaces sp ON sp.id = m.space_id AND sp.user_id = u.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND sp.public_id = ? AND sp.is_deleted = 0`

	var total int64
	if err := sqlx.GetContext(ctx, conn, &total, countSQL, userID, spaceID); err != nil {
		return cognorautil.Page[Material]{}, fmt.Errorf("count reading materials: %w", err)
	}

	const listSQL = `
SELECT m.id, m.public_id, m.title, m.summary, m.source_type, m.parse_status,
       m.version, COALESCE(pr.percent, 0) AS progress_percent, m.updated_at
  FROM reading_materials m
  JOIN users u ON u.id = m.user_id
  JOIN learning_spaces sp ON sp.id = m.space_id AND sp.user_id = u.id
  LEFT JOIN reading_progress pr ON pr.material_id = m.id AND pr.user_id = u.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND sp.public_id = ? AND sp.is_deleted = 0
 ORDER BY m.updated_at DESC, m.id DESC
 LIMIT ? OFFSET ?`

	var rows []materialRow
	if err := sqlx.SelectContext(ctx, conn, &rows, listSQL, userID, spaceID, s, offset); err != nil {
		return cognorautil.Page[Material]{}, fmt.Errorf("list reading materials: %w", err)
	}
	items := make([]Material, 0, len(rows))
	for _, row := range rows {
		items = append(items, row.toMaterial())
	}
	return cognorautil.Page[Material]{
		Items:   items,
		Page:    p,
		Size:    s,
		Total:   total,
		HasNext: int64(offset+len(items)) < total,
	}, nil
}

// GetMaterial 读取归属于指定用户与空间的单个资料元数据。
func (r *MySQLRepo) GetMaterial(
	ctx context.Context,
	userID, spaceID, materialID string,
) (Material, error) {
	row, err := r.loadMaterialRow(ctx, r.db.Conn(ctx), userID, spaceID, materialID)
	if err != nil {
		return Material{}, err
	}
	return row.toMaterial(), nil
}

// GetSections 读取单个资料元数据、全部有序章节与当前进度百分比。
func (r *MySQLRepo) GetSections(
	ctx context.Context,
	userID, spaceID, materialID string,
) (Material, []Section, float64, error) {
	conn := r.db.Conn(ctx)
	matRow, err := r.loadMaterialRow(ctx, conn, userID, spaceID, materialID)
	if err != nil {
		return Material{}, nil, 0, err
	}

	const secSQL = `
SELECT public_id, section_index, page_no, title, text, anchor
  FROM reading_sections
 WHERE material_id = ?
 ORDER BY section_index ASC, id ASC
 LIMIT ?`

	var rows []sectionRow
	if err := sqlx.SelectContext(ctx, conn, &rows, secSQL, matRow.ID, MaxSectionsPerMat); err != nil {
		return Material{}, nil, 0, fmt.Errorf("list reading sections: %w", err)
	}
	secs := make([]Section, 0, len(rows))
	for _, row := range rows {
		secs = append(secs, Section(row))
	}
	mat := matRow.toMaterial()
	return mat, secs, mat.ProgressPercent, nil
}

// GetProgress 读取用户在指定资料上的阅读进度；若尚未保存进度则返回 0% 默认对象。
func (r *MySQLRepo) GetProgress(
	ctx context.Context,
	userID, spaceID, materialID string,
) (Progress, error) {
	conn := r.db.Conn(ctx)
	matRow, err := r.loadMaterialRow(ctx, conn, userID, spaceID, materialID)
	if err != nil {
		return Progress{}, err
	}

	const query = `
SELECT sec.public_id AS section_public_id, pr.anchor, pr.percent, pr.updated_at
  FROM reading_progress pr
  JOIN users u ON u.id = pr.user_id
  LEFT JOIN reading_sections sec ON sec.id = pr.section_id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND pr.material_id = ?
 LIMIT 1`

	var row progressRow
	err = sqlx.GetContext(ctx, conn, &row, query, userID, matRow.ID)
	if errors.Is(err, sql.ErrNoRows) {
		return Progress{MaterialID: matRow.PublicID}, nil
	}
	if err != nil {
		return Progress{}, fmt.Errorf("get reading progress: %w", err)
	}
	return Progress{
		MaterialID: matRow.PublicID,
		SectionID:  row.SectionPublicID.String,
		Anchor:     row.Anchor.String,
		Percent:    row.Percent,
		UpdatedAt:  row.UpdatedAt.UTC(),
	}, nil
}

// SaveProgress 在事务内校验资料与章节归属并 upsert 阅读进度。
func (r *MySQLRepo) SaveProgress(
	ctx context.Context,
	userID, spaceID, materialID string,
	sec Section,
	percent float64,
) (Material, error) {
	now := r.clk.Now().UTC()
	var updated Material

	err := r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		const targetSQL = `
SELECT u.id AS user_id, m.id AS material_id, sec.id AS section_id
  FROM reading_materials m
  JOIN users u ON u.id = m.user_id
  JOIN learning_spaces sp ON sp.id = m.space_id AND sp.user_id = u.id
  JOIN reading_sections sec ON sec.material_id = m.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND sp.public_id = ? AND sp.is_deleted = 0
   AND m.public_id = ? AND sec.public_id = ?
   FOR UPDATE`

		var target progressTarget
		err := sqlx.GetContext(txCtx, conn, &target, targetSQL, userID, spaceID, materialID, sec.PublicID)
		if errors.Is(err, sql.ErrNoRows) {
			return ErrSectionNotFound
		}
		if err != nil {
			return fmt.Errorf("lock reading progress target: %w", err)
		}

		const upsertSQL = `
INSERT INTO reading_progress (user_id, material_id, section_id, anchor, percent, updated_at)
VALUES (?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    section_id = VALUES(section_id),
    anchor = VALUES(anchor),
    percent = VALUES(percent),
    updated_at = VALUES(updated_at)`

		if _, err := conn.ExecContext(
			txCtx, upsertSQL,
			target.UserID, target.MaterialID, target.SectionID, sec.Anchor, percent, now,
		); err != nil {
			return fmt.Errorf("upsert reading progress: %w", err)
		}

		row, err := r.loadMaterialRow(txCtx, conn, userID, spaceID, materialID)
		if err != nil {
			return err
		}
		updated = row.toMaterial()
		return nil
	})
	if err != nil {
		return Material{}, err
	}
	return updated, nil
}

func (r *MySQLRepo) loadMaterialRow(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID, materialID string,
) (materialRow, error) {
	const query = `
SELECT m.id, m.public_id, m.title, m.summary, m.source_type, m.parse_status,
       m.version, COALESCE(pr.percent, 0) AS progress_percent, m.updated_at
  FROM reading_materials m
  JOIN users u ON u.id = m.user_id
  JOIN learning_spaces sp ON sp.id = m.space_id AND sp.user_id = u.id
  LEFT JOIN reading_progress pr ON pr.material_id = m.id AND pr.user_id = u.id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND sp.public_id = ? AND sp.is_deleted = 0
   AND m.public_id = ?
 LIMIT 1`

	var row materialRow
	err := sqlx.GetContext(ctx, conn, &row, query, userID, spaceID, materialID)
	if errors.Is(err, sql.ErrNoRows) {
		return materialRow{}, ErrMaterialNotFound
	}
	if err != nil {
		return materialRow{}, fmt.Errorf("load reading material: %w", err)
	}
	return row, nil
}

func (r materialRow) toMaterial() Material {
	return Material{
		PublicID:        r.PublicID,
		Title:           r.Title,
		Summary:         r.Summary,
		SourceType:      SourceType(r.SourceType),
		ParseStatus:     ParseStatus(r.ParseStatus),
		Version:         r.Version,
		ProgressPercent: r.ProgressPercent,
		UpdatedAt:       r.UpdatedAt.UTC(),
	}
}
