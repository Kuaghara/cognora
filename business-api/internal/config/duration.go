// Package config 是全仓唯一允许读取 app.yaml 与环境变量的配置入口。
package config

import (
	"fmt"
	"strconv"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

// Duration 扩展 time.Duration，支持配置中的天单位（如 "30d"、"90d"）。
type Duration time.Duration

// Std 转换为标准库 time.Duration。
func (d Duration) Std() time.Duration { return time.Duration(d) }

// UnmarshalYAML 解析 YAML 字符串时长。
func (d *Duration) UnmarshalYAML(node *yaml.Node) error {
	var raw string
	if err := node.Decode(&raw); err != nil {
		return err
	}
	parsed, err := parseDuration(raw)
	if err != nil {
		return err
	}
	*d = Duration(parsed)
	return nil
}

func parseDuration(raw string) (time.Duration, error) {
	val := strings.TrimSpace(raw)
	if val == "" {
		return 0, fmt.Errorf("empty duration")
	}
	if strings.HasSuffix(val, "d") {
		days, err := strconv.Atoi(strings.TrimSuffix(val, "d"))
		if err != nil {
			return 0, fmt.Errorf("parse day duration %q: %w", raw, err)
		}
		return time.Duration(days) * 24 * time.Hour, nil
	}
	parsed, err := time.ParseDuration(val)
	if err != nil {
		return 0, fmt.Errorf("parse duration %q: %w", raw, err)
	}
	return parsed, nil
}
