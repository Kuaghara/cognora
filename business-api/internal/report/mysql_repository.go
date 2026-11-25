package report

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"time"
)

var _ Repository = (*MySQLRepository)(nil)

// MySQLRepository aggregates weekly statistics from business_db.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a live weekly-report repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("report database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) AggregateWeekly(
	ctx context.Context,
	actorUserID string,
	start time.Time,
	end time.Time,
) (WeeklyReport, error) {
	spaceID, err := r.resolveActiveSpaceID(ctx, actorUserID)
	if err != nil {
		return WeeklyReport{}, err
	}
	result := WeeklyReport{
		UserID:    actorUserID,
		SpaceID:   spaceID,
		WeekStart: start,
		WeekEnd:   end,
	}
	daily := make(map[string]DailyStat, 7)
	for offset := 0; offset < 7; offset++ {
		day := start.AddDate(0, 0, offset).Format("2006-01-02")
		daily[day] = DailyStat{Date: day}
	}

	problemRows, err := r.db.QueryContext(
		ctx,
		`SELECT DATE_FORMAT(p.created_at, '%Y-%m-%d'), COUNT(*),
		        COALESCE(SUM(CASE WHEN p.is_correct = 1 THEN 1 ELSE 0 END), 0)
		   FROM problem_records p
		   JOIN users u ON u.id = p.user_id
		   JOIN learning_spaces s ON s.id = p.space_id
		  WHERE u.public_id = ? AND s.public_id = ?
		    AND p.created_at >= ? AND p.created_at < ?
		  GROUP BY DATE_FORMAT(p.created_at, '%Y-%m-%d')`,
		actorUserID,
		spaceID,
		start,
		end.Add(time.Nanosecond),
	)
	if err != nil {
		return WeeklyReport{}, fmt.Errorf("aggregate weekly problems: %w", err)
	}
	for problemRows.Next() {
		var day string
		var count, correct int
		if err := problemRows.Scan(&day, &count, &correct); err != nil {
			_ = problemRows.Close()
			return WeeklyReport{}, fmt.Errorf("scan weekly problem statistics: %w", err)
		}
		if len(day) >= 10 {
			day = day[:10]
		}
		item, ok := daily[day]
		if !ok {
			item = DailyStat{Date: day}
		}
		item.ProblemCount = count
		item.CorrectCount = correct
		daily[day] = item
		result.ProblemCount += count
		result.CorrectCount += correct
	}
	if err := problemRows.Close(); err != nil {
		return WeeklyReport{}, fmt.Errorf("close weekly problem rows: %w", err)
	}
	if err := problemRows.Err(); err != nil {
		return WeeklyReport{}, fmt.Errorf("iterate weekly problems: %w", err)
	}

	reciteRows, err := r.db.QueryContext(
		ctx,
		`SELECT DATE_FORMAT(rec.created_at, '%Y-%m-%d'), COUNT(*), COALESCE(SUM(rec.accuracy), 0)
		   FROM recite_records rec
		   JOIN users u ON u.id = rec.user_id
		   JOIN learning_spaces s ON s.id = rec.space_id
		  WHERE u.public_id = ? AND s.public_id = ?
		    AND rec.created_at >= ? AND rec.created_at < ?
		  GROUP BY DATE_FORMAT(rec.created_at, '%Y-%m-%d')`,
		actorUserID,
		spaceID,
		start,
		end.Add(time.Nanosecond),
	)
	if err != nil {
		return WeeklyReport{}, fmt.Errorf("aggregate weekly recitations: %w", err)
	}
	var totalReciteAccuracySum float64
	for reciteRows.Next() {
		var day string
		var count int
		var accuracySum float64
		if err := reciteRows.Scan(&day, &count, &accuracySum); err != nil {
			_ = reciteRows.Close()
			return WeeklyReport{}, fmt.Errorf("scan weekly recitation statistics: %w", err)
		}
		if len(day) >= 10 {
			day = day[:10]
		}
		item, ok := daily[day]
		if !ok {
			item = DailyStat{Date: day}
		}
		item.ReciteCount = count
		if count > 0 {
			item.AverageAccuracy = accuracySum / float64(count)
		}
		daily[day] = item
		result.ReciteCount += count
		totalReciteAccuracySum += accuracySum
	}
	if err := reciteRows.Close(); err != nil {
		return WeeklyReport{}, fmt.Errorf("close weekly recitation rows: %w", err)
	}
	if err := reciteRows.Err(); err != nil {
		return WeeklyReport{}, fmt.Errorf("iterate weekly recitations: %w", err)
	}

	tags, err := r.aggregateTags(ctx, actorUserID, spaceID, start, end)
	if err != nil {
		return WeeklyReport{}, err
	}
	result.KnowledgeTags = tags
	result.Daily = make([]DailyStat, 0, 7)
	for offset := 0; offset < 7; offset++ {
		day := start.AddDate(0, 0, offset).Format("2006-01-02")
		result.Daily = append(result.Daily, daily[day])
	}
	if result.ReciteCount > 0 {
		result.AverageAccuracy = totalReciteAccuracySum / float64(result.ReciteCount)
	}
	return result, nil
}

func (r *MySQLRepository) resolveActiveSpaceID(
	ctx context.Context,
	actorUserID string,
) (string, error) {
	var spaceID string
	err := r.db.QueryRowContext(
		ctx,
		`SELECT s.public_id
		   FROM learning_spaces s
		   JOIN users u ON u.id = s.user_id
		  WHERE u.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0`,
		actorUserID,
	).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	if err != nil {
		return "", fmt.Errorf("resolve report active space: %w", err)
	}
	return spaceID, nil
}

func (r *MySQLRepository) aggregateTags(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	start time.Time,
	end time.Time,
) ([]KnowledgeTagStat, error) {
	rows, err := r.db.QueryContext(
		ctx,
		`SELECT p.is_correct, p.knowledge_tags_json
		   FROM problem_records p
		   JOIN users u ON u.id = p.user_id
		   JOIN learning_spaces s ON s.id = p.space_id
		  WHERE u.public_id = ? AND s.public_id = ?
		    AND p.created_at >= ? AND p.created_at < ?`,
		actorUserID,
		spaceID,
		start,
		end.Add(time.Nanosecond),
	)
	if err != nil {
		return nil, fmt.Errorf("query weekly knowledge tags: %w", err)
	}
	defer rows.Close()

	stats := make(map[string]KnowledgeTagStat)
	for rows.Next() {
		var correct sql.NullBool
		var raw []byte
		if err := rows.Scan(&correct, &raw); err != nil {
			return nil, fmt.Errorf("scan weekly knowledge tags: %w", err)
		}
		var tags []string
		if len(raw) > 0 {
			if err := json.Unmarshal(raw, &tags); err != nil {
				return nil, fmt.Errorf("decode weekly knowledge tags: %w", err)
			}
		}
		for _, tag := range tags {
			if tag == "" {
				continue
			}
			item := stats[tag]
			item.KnowledgeTag = tag
			item.ProblemCount++
			if correct.Valid && !correct.Bool {
				item.WrongCount++
			}
			stats[tag] = item
		}
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate weekly knowledge tags: %w", err)
	}
	result := make([]KnowledgeTagStat, 0, len(stats))
	for _, item := range stats {
		result = append(result, item)
	}
	sort.Slice(result, func(i, j int) bool {
		if result[i].ProblemCount == result[j].ProblemCount {
			return result[i].KnowledgeTag < result[j].KnowledgeTag
		}
		return result[i].ProblemCount > result[j].ProblemCount
	})
	return result, nil
}
