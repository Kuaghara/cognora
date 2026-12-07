package httptransport

import (
	"context"
	"errors"
	"net/http"

	"github.com/Kuaghara/complection/business-api/internal/wsticket"
)

const apiCodeWSTicketInvalid = 4012

// WSTicketService is the ticket boundary consumed by the standalone route.
type WSTicketService interface {
	Issue(ctx context.Context, input wsticket.IssueInput) (wsticket.TicketDTO, error)
	Consume(ctx context.Context, input wsticket.ConsumeInput) (wsticket.ConsumedTicket, error)
}

// WSTicketDependencies contains the boundaries needed to mount the route.
type WSTicketDependencies struct {
	Tickets             WSTicketService
	AccessTokenVerifier AccessTokenVerifier
}

type wsTicketRequest struct {
	Purpose    string `json:"purpose"`
	ResourceID string `json:"resourceId"`
}

type wsTicketEndpoint struct {
	tickets WSTicketService
}

// NewWSTicketHandler returns a standalone /api/auth/ws-ticket handler for
// focused use. The main API router mounts the same handler under Bearer auth.
func NewWSTicketHandler(dependencies WSTicketDependencies) (http.Handler, error) {
	if dependencies.Tickets == nil {
		return nil, errors.New("websocket ticket service is required")
	}
	if dependencies.AccessTokenVerifier == nil {
		return nil, errors.New("access token verifier is required")
	}

	authAPI := &API{accessTokenVerifier: dependencies.AccessTokenVerifier}
	endpoint := &wsTicketEndpoint{tickets: dependencies.Tickets}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/auth/ws-ticket", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: authAPI.requireBearer(endpoint.handleIssue),
	}))
	return requestIDMiddleware(mux), nil
}

func (e *wsTicketEndpoint) handleIssue(w http.ResponseWriter, r *http.Request) {
	userPublicID, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}

	var payload wsTicketRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.Purpose) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	ticket, err := e.tickets.Issue(r.Context(), wsticket.IssueInput{
		UserPublicID: userPublicID,
		Purpose:      wsticket.Purpose(payload.Purpose),
		ResourceID:   payload.ResourceID,
	})
	if err != nil {
		writeWSTicketError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, ticket)
}

func writeWSTicketError(w http.ResponseWriter, r *http.Request, err error) {
	switch {
	case errors.Is(err, wsticket.ErrInvalidInput):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "invalid websocket ticket request")
	case errors.Is(err, wsticket.ErrInvalidTicket):
		apiWriteProblem(w, r, http.StatusUnauthorized, apiCodeWSTicketInvalid, "websocket ticket is invalid, expired, used, or does not match")
	case errors.Is(err, wsticket.ErrNoActiveSpace):
		apiWriteProblem(w, r, http.StatusConflict, apiCodeNoActiveSpace, "no active learning space")
	default:
		apiWriteError(w, r, err)
	}
}
