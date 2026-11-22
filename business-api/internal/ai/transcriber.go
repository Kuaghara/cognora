package ai

import (
	"context"
	"fmt"

	"github.com/Kuaghara/complection/business-api/internal/recite"
)

// UnavailableTranscriber is the explicit ASR finalization boundary until the
// business-api owns an audio stream/upload handoff. It never fabricates text.
type UnavailableTranscriber struct{}

// NewUnavailableTranscriber returns the fail-closed recite ASR adapter.
func NewUnavailableTranscriber() recite.Transcriber {
	return UnavailableTranscriber{}
}

func (UnavailableTranscriber) Finalize(
	context.Context,
	string,
) (recite.ASRResult, error) {
	return recite.ASRResult{}, fmt.Errorf(
		"%w: audio finalization is not connected",
		recite.ErrASRUnavailable,
	)
}

func (UnavailableTranscriber) Cancel(context.Context, string) error { return nil }

var _ recite.Transcriber = UnavailableTranscriber{}
