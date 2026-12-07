package httptransport

import (
	"bytes"
	"context"
	"errors"
	"io"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/idempotency"
)

// idempotentSSE reserves a streaming mutation before it starts and persists a
// bounded copy of the completed SSE transcript. A duplicate request with the
// same key replays that transcript instead of starting another Run.
func (a *API) idempotentSSE(next http.HandlerFunc) http.HandlerFunc {
	if a.idempotency == nil {
		return next
	}
	return func(w http.ResponseWriter, r *http.Request) {
		key, err := apiMutationIdempotencyKey(r)
		if err != nil {
			apiWriteError(w, r, err)
			return
		}
		if len(key) > 128 {
			apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "invalid idempotency key")
			return
		}
		actor, err := apiActorPublicID(r)
		if err != nil {
			apiWriteError(w, r, err)
			return
		}
		body, err := io.ReadAll(io.LimitReader(r.Body, idempotencyMaxBody+1))
		if err != nil {
			apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "request body could not be read")
			return
		}
		if len(body) > idempotencyMaxBody {
			apiWriteProblem(w, r, http.StatusRequestEntityTooLarge, apiCodeInvalid, "request body is too large")
			return
		}
		r.Body = io.NopCloser(bytes.NewReader(body))
		path := r.URL.EscapedPath()
		if r.URL.RawQuery != "" {
			path += "?" + r.URL.RawQuery
		}
		requestHash := hashIdempotentRequest(r.Method, path, body)
		claim, err := a.idempotency.Claim(
			r.Context(),
			actor,
			key,
			r.Method,
			path,
			requestHash,
			idempotencyTTL,
		)
		switch {
		case errors.Is(err, idempotency.ErrConflict):
			apiWriteProblem(
				w,
				r,
				http.StatusConflict,
				apiCodeIdempotencyConflict,
				"idempotency key was used for a different request",
			)
			return
		case errors.Is(err, idempotency.ErrInProgress):
			apiWriteProblem(
				w,
				r,
				http.StatusConflict,
				apiCodeOperationRunning,
				"idempotent operation is still running",
			)
			return
		case err != nil:
			apiWriteError(w, r, err)
			return
		}
		if claim.Snapshot != nil {
			writeIdempotentSnapshot(w, *claim.Snapshot)
			return
		}

		captured := newStreamingCaptureResponseWriter(w)
		next(captured, r)
		status := captured.status
		if status == 0 {
			status = http.StatusOK
		}
		if status < 200 || status >= 300 || captured.overflow ||
			!isStableSSETranscript(captured.body.Bytes()) {
			releaseIdempotency(a.idempotency, actor, key, requestHash)
			return
		}
		completeCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		completeErr := a.idempotency.Complete(
			completeCtx,
			actor,
			key,
			requestHash,
			idempotency.Snapshot{
				Status:  status,
				Headers: snapshotHeaders(captured.Header()),
				Body:    append([]byte(nil), captured.body.Bytes()...),
			},
		)
		cancel()
		if completeErr != nil {
			log.Printf("complete idempotent SSE response: %v", completeErr)
			releaseIdempotency(a.idempotency, actor, key, requestHash)
		}
	}
}

func snapshotHeaders(header http.Header) map[string]string {
	headers := make(map[string]string, len(header))
	for name := range header {
		headers[name] = header.Get(name)
	}
	return headers
}

type streamingCaptureResponseWriter struct {
	writer   http.ResponseWriter
	status   int
	body     bytes.Buffer
	overflow bool
}

func newStreamingCaptureResponseWriter(writer http.ResponseWriter) *streamingCaptureResponseWriter {
	return &streamingCaptureResponseWriter{writer: writer}
}

func (w *streamingCaptureResponseWriter) Header() http.Header {
	return w.writer.Header()
}

func (w *streamingCaptureResponseWriter) WriteHeader(status int) {
	if w.status != 0 {
		return
	}
	w.status = status
	w.writer.WriteHeader(status)
}

func (w *streamingCaptureResponseWriter) Write(data []byte) (int, error) {
	if w.status == 0 {
		w.WriteHeader(http.StatusOK)
	}
	if !w.overflow {
		if w.body.Len()+len(data) > idempotencyMaxResponse {
			w.overflow = true
		} else {
			_, _ = w.body.Write(data)
		}
	}
	return w.writer.Write(data)
}

func (w *streamingCaptureResponseWriter) Flush() {
	if w.status == 0 {
		w.WriteHeader(http.StatusOK)
	}
	if flusher, ok := w.writer.(http.Flusher); ok {
		flusher.Flush()
	}
}

func (w *streamingCaptureResponseWriter) Unwrap() http.ResponseWriter {
	return w.writer
}

func isStableSSETranscript(body []byte) bool {
	terminal := false
	for _, line := range strings.Split(string(body), "\n") {
		switch strings.TrimSpace(line) {
		case "event: error":
			return false
		case "event: done", "event: input_required":
			terminal = true
		}
	}
	return terminal
}
