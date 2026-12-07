package config

import (
	"fmt"
	"strconv"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

// Duration is a YAML duration string represented as a Go duration.
type Duration time.Duration

// AsDuration returns the standard library duration value.
func (d Duration) AsDuration() time.Duration {
	return time.Duration(d)
}

// UnmarshalYAML parses values such as "30s", "15m", and "30d".
func (d *Duration) UnmarshalYAML(value *yaml.Node) error {
	if value.Kind != yaml.ScalarNode {
		return fmt.Errorf("duration must be a scalar")
	}

	raw := strings.TrimSpace(value.Value)
	var parsed time.Duration
	var err error
	if strings.HasSuffix(raw, "d") {
		days, parseErr := strconv.ParseFloat(strings.TrimSuffix(raw, "d"), 64)
		if parseErr != nil {
			return fmt.Errorf("parse duration %q: %w", value.Value, parseErr)
		}
		parsed = time.Duration(days * float64(24*time.Hour))
	} else {
		parsed, err = time.ParseDuration(raw)
		if err != nil {
			return fmt.Errorf("parse duration %q: %w", value.Value, err)
		}
	}
	if parsed <= 0 {
		return fmt.Errorf("duration %q must be positive", value.Value)
	}

	*d = Duration(parsed)
	return nil
}

func (d Duration) String() string {
	return time.Duration(d).String()
}
