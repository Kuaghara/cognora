package httptransport

import (
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

type manualWrongReq struct {
	KnowledgeTag  string `json:"knowledgeTag"`
	QuestionText  string `json:"questionText"`
	WrongAnswer   string `json:"wrongAnswer"`
	CorrectAnswer string `json:"correctAnswer"`
	Note          string `json:"note"`
	Priority      int    `json:"priority"`
}

type sourceWrongReq struct {
	ItemID         string `json:"itemId"`
	KnowledgeTag   string `json:"knowledgeTag"`
	SourceRecordID string `json:"sourceRecordId"`
	QuestionText   string `json:"questionText"`
	WrongAnswer    string `json:"wrongAnswer"`
	CorrectAnswer  string `json:"correctAnswer"`
	Note           string `json:"note"`
	Priority       int    `json:"priority"`
}

type updateWrongReq struct {
	KnowledgeTag *string `json:"knowledgeTag"`
	Priority     *int    `json:"priority"`
	Note         *string `json:"note"`
}

type cleanupOCRReq struct {
	RawText        string `json:"rawText"`
	SourceRecordID string `json:"sourceRecordId"`
	TextKind       string `json:"textKind"`
}

type confirmCleanupReq struct {
	SourceRecordID string `json:"sourceRecordId"`
	CorrectedText  string `json:"correctedText"`
}

func (e *routeEnv) mountWrongBookRoutes(r chi.Router) {
	if e.deps.WrongBook == nil {
		return
	}
	r.Route("/wrongbook", func(wr chi.Router) {
		wr.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
		wr.Get("/", e.api.Handle(e.handleListWrong))
		wr.With(e.dedupMW).Post("/", e.api.Handle(e.handleAddManualWrong))
		wr.With(e.dedupMW).Post("/photo/add", e.api.Handle(e.handleAddPhotoWrong))
		wr.With(e.dedupMW).Post("/recite/add", e.api.Handle(e.handleAddReciteWrong))
		wr.With(e.aiMinRL, e.aiDayRL, e.dedupMW).Post("/cleanup", e.api.Handle(e.handleCleanupOCR))
		wr.With(e.dedupMW).Post("/cleanup/confirm", e.api.Handle(e.handleConfirmCleanup))
		wr.With(e.dedupMW).Patch("/{wrongBookPublicId}", e.api.Handle(e.handleUpdateWrong))
		wr.Delete("/{wrongBookPublicId}", e.api.Handle(e.handleDeleteWrong))
	})
	r.Group(func(tr chi.Router) {
		tr.Use(e.authMW, e.genRL, e.timeoutMW)
		tr.Get("/knowledge-tags", e.api.Handle(e.handleKnowledgeTags))
	})
}

func (e *routeEnv) handleListWrong(c *Context) error {
	sortBy := wrongbook.SortBy(strings.ToUpper(strings.TrimSpace(c.Query("sort"))))
	page, err := e.deps.WrongBook.List(c.Ctx(), c.UserID(), wrongbook.ListFilter{
		Page:         parseQueryInt(c, "page", 1),
		Size:         parseQueryInt(c, "size", wrongbook.DefaultPageSize),
		KnowledgeTag: c.Query("knowledgeTag"),
		Sort:         sortBy,
	})
	if err != nil {
		return err
	}
	return c.OK(page)
}

func (e *routeEnv) handleAddManualWrong(c *Context) error {
	var req manualWrongReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	entry, err := e.deps.WrongBook.AddManual(c.Ctx(), c.UserID(), wrongbook.ManualAddIn{
		KnowledgeTag:  req.KnowledgeTag,
		QuestionText:  req.QuestionText,
		WrongAnswer:   req.WrongAnswer,
		CorrectAnswer: req.CorrectAnswer,
		Note:          req.Note,
		Priority:      req.Priority,
	})
	if err != nil {
		return err
	}
	return c.OK(entry)
}

func (e *routeEnv) handleAddPhotoWrong(c *Context) error {
	var req sourceWrongReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	entry, err := e.deps.WrongBook.AddFromPhoto(c.Ctx(), c.UserID(), wrongbook.PhotoAddIn{
		ItemID:         req.ItemID,
		KnowledgeTag:   req.KnowledgeTag,
		SourceRecordID: req.SourceRecordID,
		QuestionText:   req.QuestionText,
		WrongAnswer:    req.WrongAnswer,
		CorrectAnswer:  req.CorrectAnswer,
		Note:           req.Note,
		Priority:       req.Priority,
	})
	if err != nil {
		return err
	}
	return c.OK(entry)
}

func (e *routeEnv) handleAddReciteWrong(c *Context) error {
	var req sourceWrongReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	entry, err := e.deps.WrongBook.AddFromRecite(c.Ctx(), c.UserID(), wrongbook.ReciteAddIn{
		ItemID:         req.ItemID,
		KnowledgeTag:   req.KnowledgeTag,
		SourceRecordID: req.SourceRecordID,
		QuestionText:   req.QuestionText,
		WrongAnswer:    req.WrongAnswer,
		CorrectAnswer:  req.CorrectAnswer,
		Note:           req.Note,
		Priority:       req.Priority,
	})
	if err != nil {
		return err
	}
	return c.OK(entry)
}

func (e *routeEnv) handleUpdateWrong(c *Context) error {
	var req updateWrongReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	entry, err := e.deps.WrongBook.Update(c.Ctx(), c.UserID(), c.Param("wrongBookPublicId"), wrongbook.UpdateIn{
		KnowledgeTag: req.KnowledgeTag,
		Priority:     req.Priority,
		Note:         req.Note,
	})
	if err != nil {
		return err
	}
	return c.OK(entry)
}

func (e *routeEnv) handleDeleteWrong(c *Context) error {
	if err := e.deps.WrongBook.Delete(c.Ctx(), c.UserID(), c.Param("wrongBookPublicId")); err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}

func (e *routeEnv) handleCleanupOCR(c *Context) error {
	var req cleanupOCRReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	res, err := e.deps.WrongBook.CleanupOCR(c.Ctx(), c.UserID(), wrongbook.CleanupIn{
		RequestID:      c.RequestID(),
		RawText:        req.RawText,
		SourceRecordID: req.SourceRecordID,
		TextKind:       wrongbook.TextKind(req.TextKind),
	})
	if err != nil {
		return err
	}
	return c.OK(res)
}

func (e *routeEnv) handleConfirmCleanup(c *Context) error {
	var req confirmCleanupReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	updated, err := e.deps.WrongBook.ConfirmCleanup(c.Ctx(), c.UserID(), wrongbook.ConfirmCleanupIn{
		SourceRecordID: req.SourceRecordID,
		CorrectedText:  req.CorrectedText,
	})
	if err != nil {
		return err
	}
	return c.OK(map[string]bool{"updated": updated})
}

func (e *routeEnv) handleKnowledgeTags(c *Context) error {
	tags, err := e.deps.WrongBook.ListKnowledgeTags(c.Ctx(), c.UserID())
	if err != nil {
		return err
	}
	return c.OK(map[string]any{"items": tags})
}
