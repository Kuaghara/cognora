package httptransport

import (
	"encoding/json"
	"fmt"
	"net/http"
	"time"
)

type apiSSEWriter struct {
	writer    http.ResponseWriter
	flusher   http.Flusher
	requestID string
	seq       int
}

func newAPISSEWriter(
	w http.ResponseWriter,
	requestID string,
) (*apiSSEWriter, error) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		return nil, fmt.Errorf("%w: streaming is not supported", errInvalidRequest)
	}
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")
	return &apiSSEWriter{
		writer:    w,
		flusher:   flusher,
		requestID: requestID,
	}, nil
}

func (s *apiSSEWriter) Write(event apiSSEEvent) error {
	s.seq++
	event.RequestID = s.requestID
	event.Seq = s.seq
	event.Timestamp = time.Now().UTC().Format(time.RFC3339Nano)
	encoded, err := json.Marshal(event)
	if err != nil {
		return err
	}
	if _, err := fmt.Fprintf(s.writer, "event: %s\ndata: %s\n\n", event.Event, encoded); err != nil {
		return err
	}
	s.flusher.Flush()
	return nil
}
