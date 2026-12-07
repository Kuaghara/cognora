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
)

type MySQLRepository struct {
	db *sql.DB
}

func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("reading database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) SyncCuratedMaterials(
	ctx context.Context,
	actorUserID, spaceID string,
) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin reading material sync: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var userID, internalSpaceID int64
	err = tx.QueryRowContext(ctx, `
SELECT u.id, s.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
FOR UPDATE`, actorUserID, spaceID).Scan(&userID, &internalSpaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrMaterialNotFound
	}
	if err != nil {
		return fmt.Errorf("lock reading owner: %w", err)
	}

	rows, err := tx.QueryContext(ctx, `
SELECT c.id, c.title, COALESCE(c.summary,''), c.content, c.updated_at
FROM space_curated_content AS c
WHERE c.space_id = ? AND c.is_enabled = 1
ORDER BY c.sort_order, c.id`, internalSpaceID)
	if err != nil {
		return fmt.Errorf("list curated reading content: %w", err)
	}
	type curatedItem struct {
		id        int64
		title     string
		summary   string
		content   string
		updatedAt time.Time
	}
	var items []curatedItem
	for rows.Next() {
		var item curatedItem
		if err := rows.Scan(
			&item.id,
			&item.title,
			&item.summary,
			&item.content,
			&item.updatedAt,
		); err != nil {
			rows.Close()
			return fmt.Errorf("scan curated reading content: %w", err)
		}
		items = append(items, item)
	}
	if err := rows.Close(); err != nil {
		return fmt.Errorf("close curated reading content: %w", err)
	}
	if err := rows.Err(); err != nil {
		return fmt.Errorf("iterate curated reading content: %w", err)
	}

	if len(items) == 0 {
		var existingMaterials int
		if countErr := tx.QueryRowContext(
			ctx,
			`SELECT COUNT(*) FROM reading_materials WHERE user_id = ? AND space_id = ?`,
			userID,
			internalSpaceID,
		).Scan(&existingMaterials); countErr == nil && existingMaterials == 0 {
			now := time.Now().UTC()
			for idx, starter := range defaultOfficialMaterials() {
				sourceRef := fmt.Sprintf("official:starter:%d", idx+1)
				contentHash := hashText(starter.content)
				materialPublicID := deterministicPublicID(
					fmt.Sprintf("material:%s:%s", spaceID, sourceRef),
				)
				res, insertErr := tx.ExecContext(ctx, `
INSERT INTO reading_materials
    (public_id, user_id, space_id, source_type, source_ref, title, summary,
     content_hash, parse_status, version, created_at, updated_at)
VALUES (?, ?, ?, 'OFFICIAL', ?, ?, ?, ?, 'READY', 1, ?, ?)`,
					materialPublicID,
					userID,
					internalSpaceID,
					sourceRef,
					starter.title,
					starter.summary,
					contentHash,
					now,
					now,
				)
				if insertErr != nil {
					return fmt.Errorf("seed official reading material: %w", insertErr)
				}
				materialID, idErr := res.LastInsertId()
				if idErr != nil {
					return fmt.Errorf("read seeded reading material id: %w", idErr)
				}
				for _, section := range splitSections(materialPublicID, starter.content) {
					if _, secErr := tx.ExecContext(ctx, `
INSERT INTO reading_sections
    (public_id, material_id, section_index, page_no, title, text, anchor,
     created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
						section.PublicID,
						materialID,
						section.Index,
						section.PageNo,
						section.Title,
						section.Text,
						section.Anchor,
						now,
						now,
					); secErr != nil {
						return fmt.Errorf("seed official reading section: %w", secErr)
					}
				}
			}
		}
	}

	for _, item := range items {
		sourceRef := fmt.Sprintf("curated:%d", item.id)
		contentHash := hashText(item.content)
		materialPublicID := deterministicPublicID("material:" + sourceRef)
		var (
			materialID   int64
			existingHash string
		)
		err := tx.QueryRowContext(ctx, `
SELECT id, content_hash
FROM reading_materials
WHERE user_id = ? AND space_id = ? AND source_ref = ?
FOR UPDATE`, userID, internalSpaceID, sourceRef).Scan(&materialID, &existingHash)
		switch {
		case errors.Is(err, sql.ErrNoRows):
			result, insertErr := tx.ExecContext(ctx, `
INSERT INTO reading_materials
    (public_id, user_id, space_id, source_type, source_ref, title, summary,
     content_hash, parse_status, version, created_at, updated_at)
VALUES (?, ?, ?, 'OFFICIAL', ?, ?, ?, ?, 'READY', 1, ?, ?)`,
				materialPublicID,
				userID,
				internalSpaceID,
				sourceRef,
				item.title,
				item.summary,
				contentHash,
				item.updatedAt,
				item.updatedAt,
			)
			if insertErr != nil {
				return fmt.Errorf("insert curated reading material: %w", insertErr)
			}
			materialID, err = result.LastInsertId()
			if err != nil {
				return fmt.Errorf("read curated reading material id: %w", err)
			}
		case err != nil:
			return fmt.Errorf("read curated reading material: %w", err)
		case existingHash == contentHash:
			continue
		default:
			if _, err := tx.ExecContext(ctx, `
UPDATE reading_materials
SET title = ?, summary = ?, content_hash = ?, parse_status = 'READY',
    version = version + 1, updated_at = ?
WHERE id = ?`, item.title, item.summary, contentHash, item.updatedAt, materialID); err != nil {
				return fmt.Errorf("update curated reading material: %w", err)
			}
			if _, err := tx.ExecContext(
				ctx,
				`DELETE FROM reading_sections WHERE material_id = ?`,
				materialID,
			); err != nil {
				return fmt.Errorf("replace curated reading sections: %w", err)
			}
		}
		sections := splitSections(materialPublicID, item.content)
		for _, section := range sections {
			if _, err := tx.ExecContext(ctx, `
INSERT INTO reading_sections
    (public_id, material_id, section_index, page_no, title, text, anchor,
     created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
				section.PublicID,
				materialID,
				section.Index,
				section.PageNo,
				section.Title,
				section.Text,
				section.Anchor,
				item.updatedAt,
				item.updatedAt,
			); err != nil {
				return fmt.Errorf("insert curated reading section: %w", err)
			}
		}
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit reading material sync: %w", err)
	}
	return nil
}

func (r *MySQLRepository) ListMaterials(
	ctx context.Context,
	actorUserID, spaceID string,
) ([]Material, error) {
	rows, err := r.db.QueryContext(ctx, `
SELECT m.public_id, m.title, m.summary, m.source_type, m.parse_status,
       m.version, COALESCE(p.percent,0), m.updated_at
FROM reading_materials AS m
JOIN users AS u ON u.id = m.user_id
JOIN learning_spaces AS s ON s.id = m.space_id AND s.user_id = m.user_id
LEFT JOIN reading_progress AS p ON p.user_id = m.user_id AND p.material_id = m.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
ORDER BY m.updated_at DESC, m.id DESC`, actorUserID, spaceID)
	if err != nil {
		return nil, fmt.Errorf("list reading materials: %w", err)
	}
	defer rows.Close()
	items := make([]Material, 0)
	for rows.Next() {
		var item Material
		if err := rows.Scan(
			&item.PublicID,
			&item.Title,
			&item.Summary,
			&item.SourceType,
			&item.ParseStatus,
			&item.Version,
			&item.ProgressPercent,
			&item.UpdatedAt,
		); err != nil {
			return nil, fmt.Errorf("scan reading material: %w", err)
		}
		items = append(items, item)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate reading materials: %w", err)
	}
	return items, nil
}

func (r *MySQLRepository) ListMaterialsPage(
	ctx context.Context,
	actorUserID, spaceID string,
	page, size int,
) (MaterialPage, error) {
	var total int
	if err := r.db.QueryRowContext(ctx, `
SELECT COUNT(*)
FROM reading_materials AS m
JOIN users AS u ON u.id = m.user_id
JOIN learning_spaces AS s ON s.id = m.space_id AND s.user_id = m.user_id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0`,
		actorUserID,
		spaceID,
	).Scan(&total); err != nil {
		return MaterialPage{}, fmt.Errorf("count reading materials: %w", err)
	}

	offset := (page - 1) * size
	rows, err := r.db.QueryContext(ctx, `
SELECT m.public_id, m.title, m.summary, m.source_type, m.parse_status,
       m.version, COALESCE(p.percent,0), m.updated_at
FROM reading_materials AS m
JOIN users AS u ON u.id = m.user_id
JOIN learning_spaces AS s ON s.id = m.space_id AND s.user_id = m.user_id
LEFT JOIN reading_progress AS p ON p.user_id = m.user_id AND p.material_id = m.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
ORDER BY m.updated_at DESC, m.id DESC
LIMIT ? OFFSET ?`, actorUserID, spaceID, size, offset)
	if err != nil {
		return MaterialPage{}, fmt.Errorf("list reading materials page: %w", err)
	}
	defer rows.Close()
	items := make([]Material, 0, size)
	for rows.Next() {
		var item Material
		if err := rows.Scan(
			&item.PublicID,
			&item.Title,
			&item.Summary,
			&item.SourceType,
			&item.ParseStatus,
			&item.Version,
			&item.ProgressPercent,
			&item.UpdatedAt,
		); err != nil {
			return MaterialPage{}, fmt.Errorf("scan reading material page: %w", err)
		}
		items = append(items, item)
	}
	if err := rows.Err(); err != nil {
		return MaterialPage{}, fmt.Errorf("iterate reading materials page: %w", err)
	}
	return MaterialPage{
		Items:   items,
		Page:    page,
		Size:    size,
		Total:   total,
		HasNext: offset+len(items) < total,
	}, nil
}
func (r *MySQLRepository) GetSections(
	ctx context.Context,
	actorUserID, spaceID, materialPublicID string,
) (Material, []Section, float64, error) {
	var (
		materialID int64
		material   Material
		progress   float64
	)
	err := r.db.QueryRowContext(ctx, `
SELECT m.id, m.public_id, m.title, m.summary, m.source_type, m.parse_status,
       m.version, COALESCE(p.percent,0), m.updated_at
FROM reading_materials AS m
JOIN users AS u ON u.id = m.user_id
JOIN learning_spaces AS s ON s.id = m.space_id AND s.user_id = m.user_id
LEFT JOIN reading_progress AS p ON p.user_id = m.user_id AND p.material_id = m.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND m.public_id = ?`, actorUserID, spaceID, materialPublicID).Scan(
		&materialID,
		&material.PublicID,
		&material.Title,
		&material.Summary,
		&material.SourceType,
		&material.ParseStatus,
		&material.Version,
		&progress,
		&material.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Material{}, nil, 0, ErrMaterialNotFound
	}
	if err != nil {
		return Material{}, nil, 0, fmt.Errorf("get reading material: %w", err)
	}
	rows, err := r.db.QueryContext(ctx, `
SELECT public_id, section_index, page_no, title, text, anchor
FROM reading_sections
WHERE material_id = ?
ORDER BY section_index`, materialID)
	if err != nil {
		return Material{}, nil, 0, fmt.Errorf("list reading sections: %w", err)
	}
	defer rows.Close()
	sections := make([]Section, 0)
	for rows.Next() {
		var section Section
		if err := rows.Scan(
			&section.PublicID,
			&section.Index,
			&section.PageNo,
			&section.Title,
			&section.Text,
			&section.Anchor,
		); err != nil {
			return Material{}, nil, 0, fmt.Errorf("scan reading section: %w", err)
		}
		sections = append(sections, section)
	}
	if err := rows.Err(); err != nil {
		return Material{}, nil, 0, fmt.Errorf("iterate reading sections: %w", err)
	}
	return material, sections, progress, nil
}

func (r *MySQLRepository) SaveProgress(
	ctx context.Context,
	actorUserID, spaceID, materialPublicID string,
	section Section,
	percent float64,
) (Material, error) {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Material{}, fmt.Errorf("begin reading progress transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	var (
		userID     int64
		materialID int64
		sectionID  int64
	)
	err = tx.QueryRowContext(ctx, `
SELECT u.id, m.id, sec.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN reading_materials AS m ON m.user_id = u.id AND m.space_id = s.id
JOIN reading_sections AS sec ON sec.material_id = m.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND m.public_id = ? AND sec.public_id = ?
FOR UPDATE`, actorUserID, spaceID, materialPublicID, section.PublicID).Scan(
		&userID,
		&materialID,
		&sectionID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return Material{}, ErrSectionNotFound
	}
	if err != nil {
		return Material{}, fmt.Errorf("lock reading progress target: %w", err)
	}
	if _, err := tx.ExecContext(ctx, `
INSERT INTO reading_progress
    (user_id, material_id, section_id, anchor, percent, updated_at)
VALUES (?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    section_id = VALUES(section_id),
    anchor = VALUES(anchor),
    percent = VALUES(percent),
    updated_at = VALUES(updated_at)`,
		userID,
		materialID,
		sectionID,
		section.Anchor,
		percent,
		time.Now().UTC(),
	); err != nil {
		return Material{}, fmt.Errorf("save reading progress: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return Material{}, fmt.Errorf("commit reading progress: %w", err)
	}
	items, err := r.ListMaterials(ctx, actorUserID, spaceID)
	if err != nil {
		return Material{}, err
	}
	for _, item := range items {
		if item.PublicID == materialPublicID {
			return item, nil
		}
	}
	return Material{}, ErrMaterialNotFound
}

func splitSections(materialPublicID, content string) []Section {
	paragraphs := strings.Split(strings.ReplaceAll(content, "\r\n", "\n"), "\n\n")
	normalized := make([]string, 0, len(paragraphs))
	for _, paragraph := range paragraphs {
		value := strings.TrimSpace(paragraph)
		if value == "" {
			continue
		}
		runes := []rune(value)
		for len(runes) > 0 {
			count := len(runes)
			if count > 4_000 {
				count = 4_000
			}
			normalized = append(normalized, string(runes[:count]))
			runes = runes[count:]
		}
	}
	if len(normalized) == 0 {
		normalized = []string{"暂无正文"}
	}
	result := make([]Section, 0, len(normalized))
	for index, text := range normalized {
		anchor := fmt.Sprintf("sec_%03d:p%d:0-%d", index+1, index+1, utf8.RuneCountInString(text))
		result = append(result, Section{
			PublicID: deterministicPublicID(fmt.Sprintf("%s:section:%d", materialPublicID, index)),
			Index:    index,
			PageNo:   index + 1,
			Title:    firstLine(text),
			Text:     text,
			Anchor:   anchor,
		})
	}
	return result
}

func firstLine(value string) string {
	line := strings.TrimSpace(strings.SplitN(value, "\n", 2)[0])
	runes := []rune(line)
	if len(runes) > 60 {
		runes = runes[:60]
	}
	return string(runes)
}

func hashText(value string) string {
	sum := sha256.Sum256([]byte(value))
	return fmt.Sprintf("%x", sum[:])
}

func deterministicPublicID(value string) string {
	sum := sha256.Sum256([]byte(value))
	encoding := base32.NewEncoding("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567").WithPadding(base32.NoPadding)
	return encoding.EncodeToString(sum[:16])
}

type starterMaterial struct {
	title   string
	summary string
	content string
}

func defaultOfficialMaterials() []starterMaterial {
	return []starterMaterial{
		{
			title:   "间隔重复与主动回忆学习指南",
			summary: "结合艾宾浩斯遗忘曲线与费曼输出法的高效复习框架",
			content: "主动回忆（Active Recall）的核心在于合上书本后尝试提取知识，而不是被动反复浏览笔记。研究表明，在遗忘临界点前完成提取练习，能显著加固长期记忆连接。\n\n间隔重复（Spaced Repetition）建议在第 1 天、第 3 天、第 7 天和第 15 天安排复盘。在知间中，你可以先通过背诵检查检验提取完整度，再把低于 90% 准确率的段落加入错题本并安排到周计划中。\n\n费曼输出法要求用自己的语言向初学者解释概念：如果某个步骤卡壳，就说明对应知识点还停留在表面记忆，应立即回到原资料定向补齐。",
		},
		{
			title:   "数学审题、公式拆解与错题复盘框架",
			summary: "从条件转化、常见陷阱到同类题迁移的四步复盘法",
			content: "数学解题的第一步不是急着动笔算，而是提取题干中的显性条件与隐性约束（如定义域、整数/实数范围、分母不为零、根号内非负等）。\n\n完成求解后，对错题应从四个维度归因：概念误解、公式记忆偏差、计算疏漏、思路断层。只抄写正确答案收效甚微，必须记录自己出错的那一步以及正确的转化桥梁。\n\n复盘时建议按知识点标签筛选同类错题，集中重做并在 48 小时后做一次变式巩固，直到无需提示即可流畅写出完整推导步骤。",
		},
		{
			title:   "英语与政治高频表达记忆策略",
			summary: "语块记忆、逻辑连接词与考前背诵节奏管理",
			content: "背诵长难句或主观题要点时，应避免逐字死记，优先按“总论点—分论据—关键词”拆分为 3 到 4 个意群，每个意群控制在 40 字以内，降低工作记忆负担。\n\n对于英语写作与翻译，重点积累动词搭配与逻辑连接语块（如递进、转折、因果与举例结构），在口述背诵时关注重读词与句型完整度。\n\n考前冲刺阶段建议每天固定 20 分钟做高频背诵检查，优先攻克历史准确率在 80%–90% 区间的薄弱段落，性价比最高。",
		},
	}
}
