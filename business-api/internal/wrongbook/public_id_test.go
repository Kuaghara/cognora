package wrongbook

import (
	"errors"
	"testing"
)

func TestPublicIDFormatAndBounds(t *testing.T) {
	id, err := formatPublicID(12, 13)
	if err != nil || id != "0012_0013" {
		t.Fatalf("formatPublicID(12, 13) = (%q, %v), want 0012_0013", id, err)
	}
	if !validPublicID("0012_0013") || validPublicID("12_13") || validPublicID("abcd_0001") {
		t.Fatal("validPublicID failed format validation")
	}
	if _, err := formatPublicID(10000, 1); !errors.Is(err, ErrPublicIDRange) {
		t.Fatalf("overflow userID err = %v, want ErrPublicIDRange (4098)", err)
	}
	if _, err := formatPublicID(1, 10000); !errors.Is(err, ErrPublicIDRange) {
		t.Fatalf("overflow itemID err = %v, want ErrPublicIDRange (4098)", err)
	}
	ph, err := placeholderID()
	if err != nil || !validPublicID(ph) {
		t.Fatalf("placeholderID() = (%q, %v)", ph, err)
	}
}
