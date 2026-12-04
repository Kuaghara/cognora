package assistant

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type wireCursor struct {
	Ts int64  `json:"t"`
	ID string `json:"i"`
}

func encodeCursor(at time.Time, id string) string {
	raw, err := json.Marshal(wireCursor{Ts: at.UTC().UnixMicro(), ID: id})
	if err != nil {
		return ""
	}
	return base64.RawURLEncoding.EncodeToString(raw)
}

func decodeCursor(token string) (*CursorKey, error) {
	trimmed := strings.TrimSpace(token)
	if trimmed == "" {
		return nil, nil
	}
	raw, err := base64.RawURLEncoding.DecodeString(trimmed)
	if err != nil {
		return nil, apperr.Invalid("分页游标格式不合法")
	}
	var c wireCursor
	if err := json.Unmarshal(raw, &c); err != nil || c.ID == "" || c.Ts <= 0 {
		return nil, apperr.Invalid("分页游标内容无效")
	}
	return &CursorKey{
		At: time.UnixMicro(c.Ts).UTC(),
		ID: c.ID,
	}, nil
}

func marshalCanonical(val any) (json.RawMessage, error) {
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(val); err != nil {
		return nil, err
	}
	return json.RawMessage(bytes.TrimRight(buf.Bytes(), "\n")), nil
}

func hashCanonicalJSON(raw json.RawMessage) (json.RawMessage, string, error) {
	canon, err := canonicalJSON(raw)
	if err != nil {
		return nil, "", err
	}
	return canon, cognorautil.SHA256Hex(string(canon)), nil
}
