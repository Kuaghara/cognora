package httptransport

import (
	"encoding/base64"
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
)

type photoOCRReq struct {
	FileRef     string `json:"fileRef"`
	ImageBase64 string `json:"imageBase64"`
	MimeType    string `json:"mimeType"`
}

type photoSolveReq struct {
	FileRef       string `json:"fileRef"`
	ImageBase64   string `json:"imageBase64"`
	MimeType      string `json:"mimeType"`
	ClientOCRText string `json:"clientOcrText"`
}

type photoAnswerReq struct {
	JudgeSessionID string `json:"judgeSessionId"`
	FileRef        string `json:"fileRef"`
	ImageBase64    string `json:"imageBase64"`
	MimeType       string `json:"mimeType"`
	ClientOCRText  string `json:"clientOcrText"`
}

func (e *routeEnv) mountPhotoRoutes(r chi.Router) {
	if e.deps.Photo == nil {
		return
	}
	r.Group(func(pr chi.Router) {
		pr.Use(e.authMW, e.genRL, e.ocrRL, e.photoCapMW)
		pr.With(e.timeoutMW).Post("/analyze/photo/ocr", e.api.Handle(e.handlePhotoOCR))
		pr.With(e.aiMinRL, e.aiDayRL, e.timeoutMW, e.dedupMW).Post(
			"/analyze/photo/question", e.api.Handle(e.handlePhotoSolve),
		)
		pr.With(e.aiMinRL, e.aiDayRL).Post(
			"/analyze/photo/question/stream", e.api.Handle(e.handlePhotoSolveStream),
		)
		pr.With(e.aiMinRL, e.aiDayRL, e.timeoutMW, e.dedupMW).Post(
			"/analyze/photo/answer", e.api.Handle(e.handlePhotoJudge),
		)
		pr.With(e.aiMinRL, e.aiDayRL).Post(
			"/analyze/photo/answer/stream", e.api.Handle(e.handlePhotoJudgeStream),
		)
	})
	r.Group(func(rr chi.Router) {
		rr.Use(e.authMW, e.genRL, e.timeoutMW)
		rr.Get("/photo/records", e.api.Handle(e.handleListPhotoRecords))
		rr.Get("/photo/records/{id}", e.api.Handle(e.handleGetPhotoRecord))
	})
}

func (e *routeEnv) handlePhotoOCR(c *Context) error {
	in, err := parseOCRInput(c)
	if err != nil {
		return err
	}
	res, err := e.deps.Photo.RecognizeOCR(c.Ctx(), in)
	if err != nil {
		return err
	}
	return c.OK(res)
}

func (e *routeEnv) handlePhotoSolve(c *Context) error {
	in, err := parseSolveInput(c)
	if err != nil {
		return err
	}
	res, err := e.deps.Photo.Solve(c.Ctx(), in)
	if err != nil {
		return err
	}
	return c.OK(res)
}

func (e *routeEnv) handlePhotoSolveStream(c *Context) error {
	in, err := parseSolveInput(c)
	if err != nil {
		return err
	}
	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received"})

	res, err := e.deps.Photo.SolveStream(c.Ctx(), in, func(ev photo.StreamEvent) error {
		if ev.Event == "meta" {
			return nil
		}
		return sse.send(ev.Event, map[string]any{
			"stage": ev.Stage,
			"field": ev.Field,
			"delta": ev.Delta,
		})
	})
	if err != nil {
		sse.sendError(err)
		return nil
	}
	if err := sse.send("final", map[string]any{"result": res}); err != nil {
		return nil
	}
	_ = sse.send("done", map[string]any{})
	return nil
}

func (e *routeEnv) handlePhotoJudge(c *Context) error {
	in, err := parseJudgeInput(c)
	if err != nil {
		return err
	}
	res, err := e.deps.Photo.Judge(c.Ctx(), in)
	if err != nil {
		return err
	}
	return c.OK(res)
}

func (e *routeEnv) handlePhotoJudgeStream(c *Context) error {
	in, err := parseJudgeInput(c)
	if err != nil {
		return err
	}
	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received"})

	res, err := e.deps.Photo.JudgeStream(c.Ctx(), in, func(ev photo.StreamEvent) error {
		if ev.Event == "meta" {
			return nil
		}
		return sse.send(ev.Event, map[string]any{
			"stage": ev.Stage,
			"field": ev.Field,
			"delta": ev.Delta,
		})
	})
	if err != nil {
		sse.sendError(err)
		return nil
	}
	if err := sse.send("final", map[string]any{"result": res}); err != nil {
		return nil
	}
	_ = sse.send("done", map[string]any{})
	return nil
}

func (e *routeEnv) handleListPhotoRecords(c *Context) error {
	page, err := e.deps.Photo.ListRecords(c.Ctx(), c.UserID(), photo.ListFilter{
		Page: parseQueryInt(c, "page", 1),
		Size: parseQueryInt(c, "size", photo.DefaultPageSize),
	})
	if err != nil {
		return err
	}
	return c.OK(page)
}

func (e *routeEnv) handleGetPhotoRecord(c *Context) error {
	rec, err := e.deps.Photo.GetRecord(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(rec)
}

func parseOCRInput(c *Context) (photo.OCRInput, error) {
	ct := strings.ToLower(strings.TrimSpace(c.Header("Content-Type")))
	if strings.HasPrefix(ct, "image/") {
		raw, err := c.ReadBytes(MaxPhotoBytes)
		if err != nil {
			return photo.OCRInput{}, err
		}
		mime := strings.Split(ct, ";")[0]
		return photo.OCRInput{
			ActorID:   c.UserID(),
			RequestID: c.RequestID(),
			Image:     raw,
			MimeType:  strings.TrimSpace(mime),
		}, nil
	}
	var req photoOCRReq
	if err := c.Bind(&req); err != nil {
		return photo.OCRInput{}, err
	}
	if strings.TrimSpace(req.FileRef) != "" {
		return photo.OCRInput{}, apperr.Invalid("暂不支持 fileRef，请直接上传图片内容")
	}
	img, err := decodePhotoBase64(req.ImageBase64)
	if err != nil {
		return photo.OCRInput{}, err
	}
	return photo.OCRInput{
		ActorID:   c.UserID(),
		RequestID: c.RequestID(),
		Image:     img,
		MimeType:  req.MimeType,
	}, nil
}

func parseSolveInput(c *Context) (photo.SolveInput, error) {
	ct := strings.ToLower(strings.TrimSpace(c.Header("Content-Type")))
	if strings.HasPrefix(ct, "image/") {
		raw, err := c.ReadBytes(MaxPhotoBytes)
		if err != nil {
			return photo.SolveInput{}, err
		}
		mime := strings.Split(ct, ";")[0]
		return photo.SolveInput{
			ActorID:   c.UserID(),
			RequestID: c.RequestID(),
			Image:     raw,
			MimeType:  strings.TrimSpace(mime),
		}, nil
	}
	var req photoSolveReq
	if err := c.Bind(&req); err != nil {
		return photo.SolveInput{}, err
	}
	if strings.TrimSpace(req.FileRef) != "" {
		return photo.SolveInput{}, apperr.Invalid("暂不支持 fileRef，请直接上传图片内容")
	}
	img, err := decodePhotoBase64(req.ImageBase64)
	if err != nil {
		return photo.SolveInput{}, err
	}
	return photo.SolveInput{
		ActorID:       c.UserID(),
		RequestID:     c.RequestID(),
		Image:         img,
		MimeType:      req.MimeType,
		ClientOCRText: req.ClientOCRText,
	}, nil
}

func parseJudgeInput(c *Context) (photo.JudgeInput, error) {
	ct := strings.ToLower(strings.TrimSpace(c.Header("Content-Type")))
	if strings.HasPrefix(ct, "image/") {
		raw, err := c.ReadBytes(MaxPhotoBytes)
		if err != nil {
			return photo.JudgeInput{}, err
		}
		mime := strings.Split(ct, ";")[0]
		return photo.JudgeInput{
			ActorID:        c.UserID(),
			RequestID:      c.RequestID(),
			JudgeSessionID: strings.TrimSpace(c.Query("judgeSessionId")),
			Image:          raw,
			MimeType:       strings.TrimSpace(mime),
		}, nil
	}
	var req photoAnswerReq
	if err := c.Bind(&req); err != nil {
		return photo.JudgeInput{}, err
	}
	if strings.TrimSpace(req.FileRef) != "" {
		return photo.JudgeInput{}, apperr.Invalid("暂不支持 fileRef，请直接上传图片内容")
	}
	img, err := decodePhotoBase64(req.ImageBase64)
	if err != nil {
		return photo.JudgeInput{}, err
	}
	return photo.JudgeInput{
		ActorID:        c.UserID(),
		RequestID:      c.RequestID(),
		JudgeSessionID: req.JudgeSessionID,
		Image:          img,
		MimeType:       req.MimeType,
		ClientOCRText:  req.ClientOCRText,
	}, nil
}

func decodePhotoBase64(raw string) ([]byte, error) {
	v := strings.TrimSpace(raw)
	if v == "" {
		return nil, nil
	}
	if idx := strings.Index(v, ","); idx >= 0 && strings.HasPrefix(v[:idx], "data:") {
		v = v[idx+1:]
	}
	out, err := base64.StdEncoding.DecodeString(v)
	if err != nil {
		return nil, apperr.Invalid("图片 Base64 编码不合法")
	}
	if len(out) > photo.MaxImageBytes {
		return nil, photo.ErrImageTooLarge
	}
	return out, nil
}
