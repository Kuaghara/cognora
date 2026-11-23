package wrongbook

import (
	"errors"
	"testing"
)

func TestNewPublicIDUsesReversedFourDigitSegments(t *testing.T) {
	tests := []struct {
		name   string
		userID uint64
		itemID uint64
		want   string
	}{
		{name: "documented example", userID: 12, itemID: 13, want: "0021_0031"},
		{name: "single digits", userID: 1, itemID: 2, want: "0001_0002"},
		{name: "multi digit reversal", userID: 1234, itemID: 9876, want: "4321_6789"},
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
	for _, value := range []string{"0021_0031", "0000_0000", "9999_9999"} {
		if !validPublicID(value) {
			t.Fatalf("validPublicID(%q) = false", value)
		}
	}
	for _, value := range []string{"", "0021-0031", "021_0031", "0021_031", "002a_0031", "0021_00311"} {
		if validPublicID(value) {
			t.Fatalf("validPublicID(%q) = true", value)
		}
	}
}
