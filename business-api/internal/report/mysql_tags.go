package report

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"strings"

	"github.com/jmoiron/sqlx"
)

type problemTagRow struct {
	IsCorrect sql.NullBool `db:"is_correct"`
	RawTags   []byte       `db:"knowledge_tags_json"`
}

type wrongTagRow struct {
	Tag   string `db:"knowledge_tag"`
	Total int    `db:"wrong_total"`
}

func (r *MySQLRepo) aggregateTags(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	tagFilter string,
) ([]KnowledgeTagStat, error) {
	const probSQL = `
SELECT is_correct, knowledge_tags_json
  FROM problem_records
 WHERE user_id = ? AND space_id = ?
   AND created_at >= ? AND created_at < ?
 ORDER BY created_at DESC, id DESC
 LIMIT ?`

	var pRows []problemTagRow
	err := sqlx.SelectContext(
		ctx, conn, &pRows, probSQL,
		owner.UserID, owner.SpaceID, win.StartUTC, win.EndUTC, maxTagRows,
	)
	if err != nil {
		return nil, fmt.Errorf("query weekly problem tags: %w", err)
	}

	stats := make(map[string]*KnowledgeTagStat)
	filter := strings.TrimSpace(tagFilter)
	for _, row := range pRows {
		if err := addProblemTags(stats, row, filter); err != nil {
			return nil, err
		}
	}

	const wrongSQL = `
SELECT knowledge_tag, COUNT(id) AS wrong_total
  FROM wrong_book
 WHERE user_id = ? AND space_id = ? AND is_deleted = 0
   AND created_at >= ? AND created_at < ?
 GROUP BY knowledge_tag
 ORDER BY wrong_total DESC, knowledge_tag ASC
 LIMIT ?`

	var wRows []wrongTagRow
	err = sqlx.SelectContext(
		ctx, conn, &wRows, wrongSQL,
		owner.UserID, owner.SpaceID, win.StartUTC, win.EndUTC, maxTagRows,
	)
	if err != nil {
		return nil, fmt.Errorf("query weekly wrong tags: %w", err)
	}
	for _, row := range wRows {
		tag := strings.TrimSpace(row.Tag)
		if tag == "" || (filter != "" && tag != filter) {
			continue
		}
		slot := getOrInitTag(stats, tag)
		if row.Total > slot.WrongCount {
			slot.WrongCount = row.Total
		}
	}

	return sortTagStats(stats), nil
}

func addProblemTags(stats map[string]*KnowledgeTagStat, row problemTagRow, filter string) error {
	if len(row.RawTags) == 0 {
		return nil
	}
	var tags []string
	if err := json.Unmarshal(row.RawTags, &tags); err != nil {
		return fmt.Errorf("decode weekly problem tags: %w", err)
	}
	for _, raw := range tags {
		tag := strings.TrimSpace(raw)
		if tag == "" || (filter != "" && tag != filter) {
			continue
		}
		slot := getOrInitTag(stats, tag)
		slot.ProblemCount++
		if row.IsCorrect.Valid && !row.IsCorrect.Bool {
			slot.WrongCount++
		}
	}
	return nil
}

func getOrInitTag(stats map[string]*KnowledgeTagStat, tag string) *KnowledgeTagStat {
	slot, ok := stats[tag]
	if !ok {
		slot = &KnowledgeTagStat{KnowledgeTag: tag}
		stats[tag] = slot
	}
	return slot
}

func sortTagStats(stats map[string]*KnowledgeTagStat) []KnowledgeTagStat {
	out := make([]KnowledgeTagStat, 0, len(stats))
	for _, item := range stats {
		out = append(out, *item)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].WrongCount != out[j].WrongCount {
			return out[i].WrongCount > out[j].WrongCount
		}
		if out[i].ProblemCount != out[j].ProblemCount {
			return out[i].ProblemCount > out[j].ProblemCount
		}
		return out[i].KnowledgeTag < out[j].KnowledgeTag
	})
	return out
}

func initReport(userID, spaceID string, win Window) WeeklyReport {
	return WeeklyReport{
		UserID:        userID,
		SpaceID:       spaceID,
		WeekStart:     win.StartCST,
		WeekEnd:       win.EndCST,
		WeekStartDate: win.StartDate,
		WeekEndDate:   win.EndDate,
		Daily:         make([]DailyStat, 0, WindowDays),
		KnowledgeTags: []KnowledgeTagStat{},
	}
}

func initDailyMap(win Window) map[string]*DailyStat {
	daily := make(map[string]*DailyStat, WindowDays)
	for i := 0; i < WindowDays; i++ {
		day := win.StartCST.AddDate(0, 0, i).Format("2006-01-02")
		daily[day] = &DailyStat{Date: day}
	}
	return daily
}

func orderedDaily(win Window, daily map[string]*DailyStat) []DailyStat {
	out := make([]DailyStat, 0, WindowDays)
	for i := 0; i < WindowDays; i++ {
		day := win.StartCST.AddDate(0, 0, i).Format("2006-01-02")
		out = append(out, *daily[day])
	}
	return out
}

func round2(v float64) float64 {
	return math.Round(v*100) / 100
}
