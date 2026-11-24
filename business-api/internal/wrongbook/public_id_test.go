package wrongbook

import (
	"errors"
	"strings"
	"testing"
)

func TestNewPublicIDUsesStrictZeroPaddedDecimalSegments(t *testing.T) {
	tests := []struct {
		name   string
		userID uint64
		itemID uint64
		want   string
	}{
		{name: "documented example", userID: 12, itemID: 13, want: "0012_0013"},
		{name: "single digits", userID: 1, itemID: 2, want: "0001_0002"},
		{name: "multi digit decimal", userID: 1234, itemID: 9876, want: "1234_9876"},
		{name: "upper bound", userID: 9999, itemID: 9999, want: "9999_9999"},
		{name: "zero", userID: 0, itemID: 0, want: "0000_0000"},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			got, err := newPublicID(test.userID, test.itemID)
			if err != nil {
				t.Fatal(err)
			}
			if got != test.want {
				t.Fatalf("newPublicID(%d,%d) = %q, want %q", test.userID, test.itemID, got, test.want)
			}
			if !validPublicID(got) {
				t.Fatalf("generated public ID %q does not match the contract", got)
			}
		})
	}
}

func TestNewPublicIDHasNoCollisionsAcrossLeftPaddedDecimalRanges(t *testing.T) {
	seen := make(map[string]struct{})
	for _, pair := range [][2]uint64{
		{1, 1},
		{1, 10},
		{10, 1},
		{10, 100},
		{100, 1},
		{100, 1000},
		{1000, 1},
		{1234, 9876},
		{9999, 9999},
	} {
		publicID, err := newPublicID(pair[0], pair[1])
		if err != nil {
			t.Fatalf("newPublicID(%d,%d): %v", pair[0], pair[1], err)
		}
		if _, exists := seen[publicID]; exists {
			t.Fatalf("duplicate public ID %q for (%d,%d)", publicID, pair[0], pair[1])
		}
		seen[publicID] = struct{}{}
	}
}

func TestNewPublicIDRejectsOutOfRangeSegments(t *testing.T) {
	tests := []struct {
		userID uint64
		itemID uint64
	}{
		{userID: 10000, itemID: 1},
		{userID: 1, itemID: 10000},
	}
	for _, test := range tests {
		if _, err := newPublicID(test.userID, test.itemID); !errors.Is(err, ErrPublicIDRange) {
			t.Fatalf("newPublicID(%d,%d) error = %v, want ErrPublicIDRange", test.userID, test.itemID, err)
		}
	}
}

func TestValidPublicID(t *testing.T) {
	for _, value := range []string{"0012_0013", "0000_0000", "9999_9999"} {
		if !validPublicID(value) {
			t.Fatalf("validPublicID(%q) = false", value)
		}
	}
	for _, value := range []string{"", "0012-0013", "012_0013", "0012_013", "001a_0013", "0012_00131"} {
		if validPublicID(value) {
			t.Fatalf("validPublicID(%q) = true", value)
		}
	}
}

func TestErrPublicIDRangeMentionsExhaustion(t *testing.T) {
	if !strings.Contains(ErrPublicIDRange.Error(), "four digits") {
		t.Fatalf("error = %q", ErrPublicIDRange)
	}
}
