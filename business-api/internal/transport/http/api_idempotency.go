package httptransport

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/idempotency"
)

const (
	idempotencyTTL         = 24 * time.Hour
	idempotencyMaxBody     = 2 << 20
	idempotencyMaxResponse = 8 << 20
)

func (a *API) idempotent(next http.HandlerFunc) http.HandlerFunc {
	if a.idempotency == nil {
		return next
	}
	return func(w http.ResponseWriter, r *http.Request) {
		key := strings.TrimSpace(r.Header.Get("Idempotency-Key"))
		if key == "" {
			apiWriteProblem(
				w,
				r,
				http.StatusBadRequest,
				apiCodeInvalid,
				"Idempotency-Key is required",
			)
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

		captured := newCapturedResponseWriter()
		next(captured, r)
		status := captured.status
		if status == 0 {
			status = http.StatusOK
		}
		headers := make(map[string]string, len(captured.header))
		for name := range captured.header {
			headers[name] = captured.header.Get(name)
		}
		if status >= 200 && status < 300 {
			if captured.overflow {
				writeCapturedResponse(w, status, captured.header, captured.body.Bytes())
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
					Headers: headers,
					Body:    append([]byte(nil), captured.body.Bytes()...),
				},
			)
			cancel()
			if completeErr != nil {
				log.Printf("complete idempotent response: %v", completeErr)
				writeCapturedResponse(w, status, captured.header, captured.body.Bytes())
				return
			}
		} else {
			releaseIdempotency(a.idempotency, actor, key, requestHash)
		}
		writeCapturedResponse(w, status, captured.header, captured.body.Bytes())
	}
}

func hashIdempotentRequest(method, path string, body []byte) string {
	hash := sha256.New()
	_, _ = hash.Write([]byte(method))
	_, _ = hash.Write([]byte{0})
	_, _ = hash.Write([]byte(path))
	_, _ = hash.Write([]byte{0})
	_, _ = hash.Write(body)
	return hex.EncodeToString(hash.Sum(nil))
}

func releaseIdempotency(
	service idempotency.Service,
	actor string,
	key string,
	requestHash string,
) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = service.Release(ctx, actor, key, requestHash)
}

func writeIdempotentSnapshot(w http.ResponseWriter, snapshot idempotency.Snapshot) {
	for name, value := range snapshot.Headers {
		w.Header().Set(name, value)
	}
	status := snapshot.Status
	if status == 0 {
		status = http.StatusOK
	}
	w.WriteHeader(status)
	_, _ = w.Write(snapshot.Body)
}

func writeCapturedResponse(
	w http.ResponseWriter,
	status int,
	headers http.Header,
	body []byte,
) {
	for name, values := range headers {
		for _, value := range values {
			w.Header().Add(name, value)
		}
	}
	w.WriteHeader(status)
	_, _ = w.Write(body)
}

type capturedResponseWriter struct {
	header   http.Header
	status   int
	body     bytes.Buffer
	overflow bool
}

func newCapturedResponseWriter() *capturedResponseWriter {
	return &capturedResponseWriter{header: make(http.Header)}
}

func (w *capturedResponseWriter) Header() http.Header {
	return w.header
}

func (w *capturedResponseWriter) WriteHeader(status int) {
	if w.status != 0 {
		return
	}
	w.status = status
}

func (w *capturedResponseWriter) Write(data []byte) (int, error) {
	if w.status == 0 {
		w.status = http.StatusOK
	}
	if w.body.Len()+len(data) > idempotencyMaxResponse {
		w.overflow = true
		return len(data), nil
	}
	return w.body.Write(data)
}
