package reading

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/base32"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const (
	maxCuratedSync = 100
	sectionChunk   = 4000
	titleMaxRunes  = 60
)

type curatedRow struct {
	ID        uint64    `db:"id"`
	Title     string    `db:"title"`
	Summary   string    `db:"summary"`
	Content   string    `db:"content"`
	UpdatedAt time.Time `db:"updated_at"`
}

type existingMat struct {
	ID          uint64 `db:"id"`
	PublicID    string `db:"public_id"`
	ContentHash string `db:"content_hash"`
}

type sectionInsert struct {
	PublicID     string    `db:"public_id"`
	MaterialID   uint64    `db:"material_id"`
	SectionIndex int       `db:"section_index"`
	PageNo       int       `db:"page_no"`
	Title        string    `db:"title"`
	Text         string    `db:"text"`
	Anchor       string    `db:"anchor"`
	CreatedAt    time.Time `db:"created_at"`
	UpdatedAt    time.Time `db:"updated_at"`
}

// SyncCurated 将学习空间启用的精选资料物化为只读 reading_materials 与 reading_sections；
// 若空间尚无精选内容与物化资料，则初始化内置学习方法指南。
func (r *MySQLRepo) SyncCurated(ctx context.Context, userID, spaceID string) error {
	return r.db.InTx(ctx, func(txCtx context.Context) error {
		conn := r.db.Conn(txCtx)
		owner, err := lockReadSpace(txCtx, conn, userID, spaceID)
		if err != nil {
			return err
		}

		curated, err := loadCurated(txCtx, conn, owner.SpaceID)
		if err != nil {
			return err
		}
		if len(curated) == 0 {
			return r.seedStarters(txCtx, conn, owner, spaceID)
		}
		for _, item := range curated {
			if err := r.upsertCurated(txCtx, conn, owner, spaceID, item); err != nil {
				return err
			}
		}
		return nil
	})
}

func lockReadSpace(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID string,
) (ownerIDs, error) {
	const query = `
SELECT u.id AS user_id, sp.id AS space_id
  FROM learning_spaces sp
  JOIN users u ON u.id = sp.user_id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND sp.public_id = ? AND sp.is_deleted = 0
   FOR UPDATE`

	var owner ownerIDs
	err := sqlx.GetContext(ctx, conn, &owner, query, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ownerIDs{}, ErrMaterialNotFound
	}
	if err != nil {
		return ownerIDs{}, fmt.Errorf("lock reading space: %w", err)
	}
	return owner, nil
}

func loadCurated(ctx context.Context, conn sqlx.ExtContext, spaceID uint64) ([]curatedRow, error) {
	const query = `
SELECT id, title, COALESCE(summary, '') AS summary, content, updated_at
  FROM space_curated_content
 WHERE space_id = ? AND is_enabled = 1
 ORDER BY sort_order ASC, id ASC
 LIMIT ?`

	var rows []curatedRow
	if err := sqlx.SelectContext(ctx, conn, &rows, query, spaceID, maxCuratedSync); err != nil {
		return nil, fmt.Errorf("load space curated content: %w", err)
	}
	return rows, nil
}

func (r *MySQLRepo) seedStarters(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner ownerIDs,
	spacePublicID string,
) error {
	const countSQL = `SELECT COUNT(id) FROM reading_materials WHERE user_id = ? AND space_id = ?`
	var existing int
	if err := sqlx.GetContext(ctx, conn, &existing, countSQL, owner.UserID, owner.SpaceID); err != nil {
		return fmt.Errorf("count space reading materials: %w", err)
	}
	if existing > 0 {
		return nil
	}

	now := r.clk.Now().UTC()
	for i, item := range defaultStarters() {
		ref := fmt.Sprintf("official:starter:%d", i+1)
		matPubID := stablePublicID(fmt.Sprintf("material:%s:%s", spacePublicID, ref))
		hash := cognorautil.SHA256Hex(item.content)
		matID, err := insertMaterial(ctx, conn, owner, matPubID, ref, item.title, item.summary, hash, now)
		if err != nil {
			return err
		}
		if err := insertSections(ctx, conn, matID, splitSections(matPubID, item.content), now); err != nil {
			return err
		}
	}
	return nil
}

func (r *MySQLRepo) upsertCurated(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner ownerIDs,
	spacePublicID string,
	item curatedRow,
) error {
	ref := fmt.Sprintf("curated:%d", item.ID)
	hash := cognorautil.SHA256Hex(item.Content)
	now := item.UpdatedAt.UTC()
	if now.IsZero() {
		now = r.clk.Now().UTC()
	}

	const findSQL = `
SELECT id, public_id, content_hash
  FROM reading_materials
 WHERE user_id = ? AND space_id = ? AND source_ref = ?
   FOR UPDATE`

	var cur existingMat
	err := sqlx.GetContext(ctx, conn, &cur, findSQL, owner.UserID, owner.SpaceID, ref)
	if errors.Is(err, sql.ErrNoRows) {
		matPubID := stablePublicID(fmt.Sprintf("material:%s:%s", spacePublicID, ref))
		matID, insErr := insertMaterial(ctx, conn, owner, matPubID, ref, item.Title, item.Summary, hash, now)
		if insErr != nil {
			return insErr
		}
		return insertSections(ctx, conn, matID, splitSections(matPubID, item.Content), now)
	}
	if err != nil {
		return fmt.Errorf("find materialized curated material: %w", err)
	}
	if cur.ContentHash == hash {
		return nil
	}

	const updateSQL = `
UPDATE reading_materials
   SET title = ?, summary = ?, content_hash = ?, version = version + 1, updated_at = ?
 WHERE id = ?`
	if _, err := conn.ExecContext(ctx, updateSQL, item.Title, item.Summary, hash, now, cur.ID); err != nil {
		return fmt.Errorf("update reading material: %w", err)
	}
	if _, err := conn.ExecContext(ctx, `DELETE FROM reading_sections WHERE material_id = ?`, cur.ID); err != nil {
		return fmt.Errorf("clear stale reading sections: %w", err)
	}
	return insertSections(ctx, conn, cur.ID, splitSections(cur.PublicID, item.Content), now)
}

func insertMaterial(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner ownerIDs,
	pubID, ref, title, summary, hash string,
	now time.Time,
) (uint64, error) {
	const sqlText = `
INSERT INTO reading_materials (
    public_id, user_id, space_id, source_type, source_ref, title,
    summary, content_hash, parse_status, version, created_at, updated_at
) VALUES (?, ?, ?, 'OFFICIAL', ?, ?, ?, ?, 'READY', 1, ?, ?)`

	res, err := conn.ExecContext(
		ctx, sqlText,
		pubID, owner.UserID, owner.SpaceID, ref, title, summary, hash, now, now,
	)
	if err != nil {
		return 0, fmt.Errorf("insert reading material: %w", err)
	}
	id, err := res.LastInsertId()
	if err != nil {
		return 0, fmt.Errorf("read reading material id: %w", err)
	}
	return uint64(id), nil
}

func insertSections(
	ctx context.Context,
	conn sqlx.ExtContext,
	materialID uint64,
	secs []Section,
	now time.Time,
) error {
	if len(secs) == 0 {
		return nil
	}
	const sqlText = `
INSERT INTO reading_sections (
    public_id, material_id, section_index, page_no,
    title, text, anchor, created_at, updated_at
) VALUES (
    :public_id, :material_id, :section_index, :page_no,
    :title, :text, :anchor, :created_at, :updated_at
)`
	rows := make([]sectionInsert, 0, len(secs))
	for _, sec := range secs {
		rows = append(rows, sectionInsert{
			PublicID:     sec.PublicID,
			MaterialID:   materialID,
			SectionIndex: sec.Index,
			PageNo:       sec.PageNo,
			Title:        sec.Title,
			Text:         sec.Text,
			Anchor:       sec.Anchor,
			CreatedAt:    now,
			UpdatedAt:    now,
		})
	}
	if _, err := sqlx.NamedExecContext(ctx, conn, sqlText, rows); err != nil {
		return fmt.Errorf("batch insert reading sections: %w", err)
	}
	return nil
}

func splitSections(materialID, content string) []Section {
	rawParas := strings.Split(strings.ReplaceAll(content, "\r\n", "\n"), "\n\n")
	chunks := make([]string, 0, len(rawParas))
	for _, p := range rawParas {
		val := strings.TrimSpace(p)
		if val == "" {
			continue
		}
		runes := []rune(val)
		for len(runes) > 0 {
			n := min(len(runes), sectionChunk)
			chunks = append(chunks, string(runes[:n]))
			runes = runes[n:]
		}
	}
	if len(chunks) == 0 {
		chunks = []string{"暂无正文"}
	}

	out := make([]Section, 0, len(chunks))
	for i, text := range chunks {
		anchor := fmt.Sprintf("sec_%03d:p%d:0-%d", i+1, i+1, utf8.RuneCountInString(text))
		out = append(out, Section{
			PublicID: stablePublicID(fmt.Sprintf("%s:section:%d", materialID, i)),
			Index:    i,
			PageNo:   i + 1,
			Title:    firstLineTitle(text),
			Text:     text,
			Anchor:   anchor,
		})
	}
	return out
}

func firstLineTitle(text string) string {
	line := strings.TrimSpace(strings.SplitN(text, "\n", 2)[0])
	runes := []rune(line)
	if len(runes) > titleMaxRunes {
		runes = runes[:titleMaxRunes]
	}
	return string(runes)
}

func stablePublicID(seed string) string {
	sum := sha256.Sum256([]byte(seed))
	enc := base32.NewEncoding("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567").WithPadding(base32.NoPadding)
	return enc.EncodeToString(sum[:16])
}

type starterDoc struct {
	title   string
	summary string
	content string
}

func defaultStarters() []starterDoc {
	return []starterDoc{
		{
			title:   "间隔重复与主动回忆学习指南",
			summary: "结合遗忘曲线与费曼输出法的高效复习框架",
			content: "主动回忆的核心在于合上书本后尝试提取知识，而不是被动反复浏览笔记。\n\n" +
				"间隔重复建议在第 1 天、第 3 天、第 7 天和第 15 天安排复盘，可配合背诵检查定位低于 90% 准确率的薄弱段落。\n\n" +
				"费曼输出法要求用自己的语言向初学者解释概念：若某一步卡壳，应立即回到原资料定向补齐。",
		},
		{
			title:   "数学审题与错题复盘框架",
			summary: "从条件转化、常见陷阱到同类题迁移的四步复盘法",
			content: "数学解题第一步是提取题干中的显性条件与隐性约束（定义域、整数范围、分母非零与根号非负）。\n\n" +
				"完成求解后对错题从概念误解、公式记忆偏差、计算疏漏与思路断层四个维度归因，记录关键转化桥梁。\n\n" +
				"复盘时按知识点标签集中重做同类错题，并在 48 小时后做变式巩固。",
		},
	}
}
