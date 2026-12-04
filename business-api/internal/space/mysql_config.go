package space

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// GetPersona 读取空间助教人设配置。
func (r *MySQLRepo) GetPersona(
	ctx context.Context,
	userID, spaceID uint64,
) (AssistantPersona, bool, error) {
	var out AssistantPersona
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &out, `
SELECT user_id, space_id, assistant_name, avatar_key, bio, updated_at
FROM assistant_personas
WHERE user_id = ? AND space_id = ?
LIMIT 1`, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return AssistantPersona{}, false, nil
	}
	if err != nil {
		return AssistantPersona{}, false, fmt.Errorf("get assistant persona: %w", err)
	}
	return out, true, nil
}

// UpsertPersona 写入或更新空间助教人设。
func (r *MySQLRepo) UpsertPersona(ctx context.Context, item AssistantPersona) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO assistant_personas
    (user_id, space_id, assistant_name, avatar_key, bio, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    assistant_name = VALUES(assistant_name),
    avatar_key = VALUES(avatar_key),
    bio = VALUES(bio),
    updated_at = VALUES(updated_at)`,
		item.UserID,
		item.SpaceID,
		item.AssistantName,
		item.AvatarKey,
		item.Bio,
		item.UpdatedAt,
		item.UpdatedAt,
	)
	if err != nil {
		return fmt.Errorf("upsert assistant persona: %w", err)
	}
	return nil
}

// GetWorkspace 读取空间副功能配置 JSON。
func (r *MySQLRepo) GetWorkspace(
	ctx context.Context,
	userID, spaceID uint64,
) ([]string, time.Time, bool, error) {
	var row struct {
		Raw       []byte    `db:"secondary_features_json"`
		UpdatedAt time.Time `db:"updated_at"`
	}
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, `
SELECT secondary_features_json, updated_at
FROM space_workspace_configs
WHERE user_id = ? AND space_id = ?
LIMIT 1`, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, time.Time{}, false, nil
	}
	if err != nil {
		return nil, time.Time{}, false, fmt.Errorf("get workspace config: %w", err)
	}
	var list []string
	if len(row.Raw) > 0 {
		if err := json.Unmarshal(row.Raw, &list); err != nil {
			return nil, time.Time{}, false, fmt.Errorf("decode workspace features: %w", err)
		}
	}
	return list, row.UpdatedAt, true, nil
}

// UpsertWorkspace 持久化规范化后的副功能白名单 JSON。
func (r *MySQLRepo) UpsertWorkspace(
	ctx context.Context,
	userID, spaceID uint64,
	features []string,
	at time.Time,
) error {
	raw, err := json.Marshal(features)
	if err != nil {
		return fmt.Errorf("encode workspace features: %w", err)
	}
	_, err = r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO space_workspace_configs
    (user_id, space_id, secondary_features_json, created_at, updated_at)
VALUES (?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    secondary_features_json = VALUES(secondary_features_json),
    updated_at = VALUES(updated_at)`,
		userID, spaceID, raw, at, at,
	)
	if err != nil {
		return fmt.Errorf("upsert workspace config: %w", err)
	}
	return nil
}

// GetFeatureData 读取空间内指定小功能 JSON 数据。
func (r *MySQLRepo) GetFeatureData(
	ctx context.Context,
	userID, spaceID uint64,
	code string,
) (FeatureData, error) {
	var row struct {
		Payload   []byte    `db:"payload_json"`
		UpdatedAt time.Time `db:"updated_at"`
	}
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, `
SELECT payload_json, updated_at
FROM space_feature_data
WHERE user_id = ? AND space_id = ? AND feature_code = ?
LIMIT 1`, userID, spaceID, code)
	if errors.Is(err, sql.ErrNoRows) {
		return FeatureData{}, apperr.ErrNotFound
	}
	if err != nil {
		return FeatureData{}, fmt.Errorf("get feature data: %w", err)
	}
	return FeatureData{
		FeatureCode: code,
		Payload:     append(json.RawMessage(nil), row.Payload...),
		UpdatedAt:   row.UpdatedAt,
	}, nil
}

// CountFeatureData 统计空间下已保存的小功能槽数量。
func (r *MySQLRepo) CountFeatureData(ctx context.Context, userID, spaceID uint64) (int, error) {
	var count int
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &count, `
SELECT COUNT(*)
FROM space_feature_data
WHERE user_id = ? AND space_id = ?`, userID, spaceID)
	if err != nil {
		return 0, fmt.Errorf("count feature data: %w", err)
	}
	return count, nil
}

// UpsertFeatureData 写入或更新空间小功能 JSON 数据。
func (r *MySQLRepo) UpsertFeatureData(
	ctx context.Context,
	userID, spaceID uint64,
	code string,
	payload json.RawMessage,
	at time.Time,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO space_feature_data
    (user_id, space_id, feature_code, payload_json, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?)
ON DUPLICATE KEY UPDATE
    payload_json = VALUES(payload_json),
    updated_at = VALUES(updated_at)`,
		userID, spaceID, code, []byte(payload), at, at,
	)
	if err != nil {
		return fmt.Errorf("upsert feature data: %w", err)
	}
	return nil
}

// DeleteFeatureData 删除空间内指定小功能数据。
func (r *MySQLRepo) DeleteFeatureData(
	ctx context.Context,
	userID, spaceID uint64,
	code string,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
DELETE FROM space_feature_data
WHERE user_id = ? AND space_id = ? AND feature_code = ?`, userID, spaceID, code)
	if err != nil {
		return fmt.Errorf("delete feature data: %w", err)
	}
	return nil
}

type curatedRow struct {
	ID           uint64    `db:"id"`
	TemplateType string    `db:"template_type"`
	Category     string    `db:"category"`
	Title        string    `db:"title"`
	Summary      string    `db:"summary"`
	Content      string    `db:"content"`
	TagsRaw      []byte    `db:"tags_json"`
	SortOrder    int       `db:"sort_order"`
	UpdatedAt    time.Time `db:"updated_at"`
}

// ListCurated 查询指定空间内启用的精选资料，按 sort_order 与 id 稳定排序。
func (r *MySQLRepo) ListCurated(
	ctx context.Context,
	spaceID uint64,
	spacePublicID string,
) ([]CuratedItem, error) {
	var rows []curatedRow
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, `
SELECT id, COALESCE(template_type, '') AS template_type,
       category, title, COALESCE(summary, '') AS summary,
       content, tags_json, sort_order, updated_at
FROM space_curated_content
WHERE space_id = ? AND is_enabled = 1
ORDER BY sort_order ASC, id ASC
LIMIT 100`, spaceID)
	if err != nil {
		return nil, fmt.Errorf("list curated content: %w", err)
	}
	return decodeCurated(rows, spacePublicID)
}

// ListCuratedFallback 为非「自定义」模板空间回退同用户同模板的其他空间精选资料。
func (r *MySQLRepo) ListCuratedFallback(
	ctx context.Context,
	userID uint64,
	tpl, targetSpacePublicID string,
) ([]CuratedItem, error) {
	var rows []curatedRow
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, `
SELECT c.id, COALESCE(c.template_type, s.template_type) AS template_type,
       c.category, c.title, COALESCE(c.summary, '') AS summary,
       c.content, c.tags_json, c.sort_order, c.updated_at
FROM space_curated_content AS c
JOIN learning_spaces AS s ON s.id = c.space_id
WHERE s.user_id = ? AND s.template_type = ? AND s.is_deleted = 0 AND c.is_enabled = 1
ORDER BY c.sort_order ASC, c.id ASC
LIMIT 100`, userID, tpl)
	if err != nil {
		return nil, fmt.Errorf("list curated fallback: %w", err)
	}
	return decodeCurated(rows, targetSpacePublicID)
}

func decodeCurated(rows []curatedRow, spacePublicID string) ([]CuratedItem, error) {
	out := make([]CuratedItem, 0, len(rows))
	for _, row := range rows {
		tags := []string{}
		if len(row.TagsRaw) > 0 {
			if err := json.Unmarshal(row.TagsRaw, &tags); err != nil {
				return nil, fmt.Errorf("decode curated tags: %w", err)
			}
		}
		out = append(out, CuratedItem{
			ID:           strconv.FormatUint(row.ID, 10),
			SpacePublic:  spacePublicID,
			TemplateType: row.TemplateType,
			Category:     row.Category,
			Title:        row.Title,
			Summary:      row.Summary,
			Content:      row.Content,
			Tags:         tags,
			SortOrder:    row.SortOrder,
			UpdatedAt:    row.UpdatedAt,
		})
	}
	return out, nil
}
