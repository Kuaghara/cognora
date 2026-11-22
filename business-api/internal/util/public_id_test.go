package util

import "testing"

func TestNewPublicID(t *testing.T) {
	first, err := NewPublicID()
	if err != nil {
		t.Fatal(err)
	}
	second, err := NewPublicID()
	if err != nil {
		t.Fatal(err)
	}
	if len(first) != 26 {
		t.Fatalf("public ID length = %d, want 26", len(first))
	}
	if first == second {
		t.Fatal("public IDs must not repeat")
	}
	for _, char := range first {
		if !((char >= '0' && char <= '9') || (char >= 'A' && char <= 'Z')) {
			t.Fatalf("public ID contains unsupported character %q", char)
		}
	}
}
