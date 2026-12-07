package plan

import (
	"fmt"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// cstZone 固定为东八区（Asia/Shanghai），避免 distroless 容器或 Windows 缺少 tzdata。
var cstZone = time.FixedZone("Asia/Shanghai", 8*3600)

// TodayCST 返回按 Asia/Shanghai 自然日截断后的 UTC 零点日期。
func TodayCST(now time.Time) time.Time {
	local := now.In(cstZone)
	return time.Date(local.Year(), local.Month(), local.Day(), 0, 0, 0, 0, time.UTC)
}

// NormalizeDate 将时间归整为纯日期（UTC 零点）。
func NormalizeDate(t time.Time) time.Time {
	return time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, time.UTC)
}

// NormalizeTimeSlot 校验 HH:MM 或 HH:MM:SS 时段顺序，并在起止齐备时自动推算分钟时长。
func NormalizeTimeSlot(startRaw, endRaw string, explicitMins *int) (string, string, *int, error) {
	startStr, startMin, hasStart, err := parseClockSlot(startRaw)
	if err != nil {
		return "", "", nil, err
	}
	endStr, endMin, hasEnd, err := parseClockSlot(endRaw)
	if err != nil {
		return "", "", nil, err
	}
	if hasStart && hasEnd && startMin >= endMin {
		return "", "", nil, apperr.Invalid("任务开始时间必须早于结束时间")
	}
	if explicitMins != nil {
		if *explicitMins < 0 || *explicitMins > 24*60 {
			return "", "", nil, apperr.Invalid("任务时长范围不合法")
		}
		v := *explicitMins
		return startStr, endStr, &v, nil
	}
	if hasStart && hasEnd {
		diff := endMin - startMin
		return startStr, endStr, &diff, nil
	}
	return startStr, endStr, nil, nil
}

func parseClockSlot(raw string) (string, int, bool, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", 0, false, nil
	}
	for _, layout := range []string{"15:04:05", "15:04"} {
		if parsed, err := time.Parse(layout, trimmed); err == nil {
			mins := parsed.Hour()*60 + parsed.Minute()
			return parsed.Format("15:04:05"), mins, true, nil
		}
	}
	return "", 0, false, apperr.Invalid(fmt.Sprintf("时间格式不合法: %s", raw))
}
