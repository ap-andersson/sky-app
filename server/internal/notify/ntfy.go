// Package notify formats alerts and publishes them to ntfy.
package notify

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Message is one ntfy notification.
type Message struct {
	Topic    string   `json:"topic"`
	Title    string   `json:"title,omitempty"`
	Message  string   `json:"message"`
	Priority int      `json:"priority,omitempty"`
	Tags     []string `json:"tags,omitempty"`
	Click    string   `json:"click,omitempty"`
	Attach   string   `json:"attach,omitempty"`
	Icon     string   `json:"icon,omitempty"` // public PNG/JPEG URL shown beside the text
	// SequenceID ties messages together: a later message with the same id replaces the
	// notification on the phone, and Delete removes it (ntfy 2.16+, Android app 1.22.2+).
	SequenceID string `json:"sequence_id,omitempty"`

	// For sync-key rules (D14), pushed to the key's devices instead of ntfy: who gets it,
	// and what the app needs to show and update it.
	Owner  string `json:"-"`
	Hex    string `json:"-"`
	Type   string `json:"-"` // ICAO type code, for the app's icon
	RuleID string `json:"-"`
	State  string `json:"-"` // live, gone or unmatched

	AlertIDs []int64 `json:"-"` // history rows this message delivers
	Summary  bool    `json:"-"` // a rate-limit summary of held-back alerts
	Delete   bool    `json:"-"` // delete notification SequenceID instead of publishing
	Update   bool    `json:"-"` // replaces an earlier notification (logged at debug level)
}

// Ntfy publishes to an ntfy server with its JSON API, which (unlike headers) carries any
// UTF-8 title.
type Ntfy struct {
	BaseURL string // e.g. https://ntfy.andynet.se
	Token   string // access token; empty for no auth
	Client  *http.Client
}

// Send publishes one message, or deletes a notification when m.Delete is set.
func (n *Ntfy) Send(ctx context.Context, m Message) error {
	base := strings.TrimRight(n.BaseURL, "/")
	var req *http.Request
	var err error
	if m.Delete {
		if m.SequenceID == "" {
			return fmt.Errorf("ntfy: delete needs a sequence id")
		}
		req, err = http.NewRequestWithContext(ctx, http.MethodDelete, base+"/"+url.PathEscape(m.Topic)+"/"+url.PathEscape(m.SequenceID), nil)
		if err != nil {
			return err
		}
	} else {
		body, err := json.Marshal(m)
		if err != nil {
			return err
		}
		req, err = http.NewRequestWithContext(ctx, http.MethodPost, base+"/", bytes.NewReader(body))
		if err != nil {
			return err
		}
		req.Header.Set("Content-Type", "application/json")
	}
	if n.Token != "" {
		req.Header.Set("Authorization", "Bearer "+n.Token)
	}
	c := n.Client
	if c == nil {
		c = &http.Client{Timeout: 10 * time.Second}
	}
	resp, err := c.Do(req)
	if err != nil {
		return fmt.Errorf("ntfy: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode/100 != 2 {
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 300))
		return fmt.Errorf("ntfy: %s: %s", resp.Status, strings.TrimSpace(string(b)))
	}
	io.Copy(io.Discard, resp.Body)
	return nil
}
