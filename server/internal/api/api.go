// Package api is the HTTP API and static file server for the web UI.
package api

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log/slog"
	"mime"
	"net/http"
	"path"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/ap-andersson/sky-alert/internal/monitor"
	"github.com/ap-andersson/sky-alert/internal/rules"
	"github.com/ap-andersson/sky-alert/internal/store"
)

// Server serves /api/* and the UI.
type Server struct {
	Store   *store.Store
	Monitor *monitor.Monitor
	UI      fs.FS // the contents of web/dist; may be empty
	// AdminViaProxy lets the web UI and admin API answer requests that came through a
	// reverse proxy. Off by default: only /api/v1/ (the sync-key API) is meant to be public,
	// and the admin side has no auth (D6).
	AdminViaProxy bool
	// Limits for the sync-key API; zero values get defaults.
	Limits KeyLimits

	keyAPI *keyAPI
}

// Handler returns the routes: the public sync-key API under /api/v1/, and the admin API
// and UI (LAN only) for everything else.
func (s *Server) Handler() http.Handler {
	top := http.NewServeMux()
	top.Handle("/api/v1/", s.v1())
	top.Handle("/", s.lanOnly(guard(s.admin())))
	return top
}

// lanOnly refuses requests that came through a reverse proxy (they carry
// X-Forwarded-For), unless AdminViaProxy is set. A second line of defence behind the
// proxy's own path rule.
func (s *Server) lanOnly(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !s.AdminViaProxy && (r.Header.Get("X-Forwarded-For") != "" || r.Header.Get("X-Forwarded-Host") != "" || r.Header.Get("Forwarded") != "") {
			http.NotFound(w, r)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Server) admin() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/status", s.status)
	mux.HandleFunc("GET /api/fields", s.fields)
	mux.HandleFunc("GET /api/rules", s.listRules)
	mux.HandleFunc("POST /api/rules", s.createRule)
	mux.HandleFunc("PUT /api/rules/{id}", s.updateRule)
	mux.HandleFunc("DELETE /api/rules/{id}", s.deleteRule)
	mux.HandleFunc("POST /api/rules/test", s.testRule)
	mux.HandleFunc("GET /api/export", s.export)
	mux.HandleFunc("POST /api/import", s.importRules)
	mux.HandleFunc("GET /api/library", s.library)
	mux.HandleFunc("POST /api/areas", s.createArea)
	mux.HandleFunc("PUT /api/areas/{id}", s.updateArea)
	mux.HandleFunc("DELETE /api/areas/{id}", s.deleteArea)
	mux.HandleFunc("POST /api/lists", s.createList)
	mux.HandleFunc("PUT /api/lists/{id}", s.updateList)
	mux.HandleFunc("DELETE /api/lists/{id}", s.deleteList)
	mux.HandleFunc("GET /api/alerts", s.alerts)
	mux.HandleFunc("GET /api/aircraft", s.aircraft)
	mux.HandleFunc("POST /api/test-notify", s.testNotify)
	mux.HandleFunc("/api/", func(w http.ResponseWriter, r *http.Request) {
		writeErr(w, http.StatusNotFound, "no such endpoint")
	})
	mux.Handle("/", s.spa())
	return mux
}

// guard requires a JSON body type on requests that change things. There is no auth yet
// (LAN only, decision D6); this at least stops other web pages from posting to the API
// from a browser, since a cross-site application/json request needs a CORS preflight,
// which this server never grants. DELETE always needs a preflight, so it needs no check.
func guard(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet && r.Method != http.MethodHead && r.Method != http.MethodDelete {
			mt, _, _ := mime.ParseMediaType(r.Header.Get("Content-Type"))
			if mt != "application/json" {
				writeErr(w, http.StatusUnsupportedMediaType, "send Content-Type: application/json")
				return
			}
		}
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]string{"error": msg})
}

func readJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid JSON: "+err.Error())
		return false
	}
	return true
}

func (s *Server) internal(w http.ResponseWriter, err error) {
	slog.Error("api", "err", err)
	writeErr(w, http.StatusInternalServerError, "internal error")
}

func (s *Server) status(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.Monitor.Status())
}

func (s *Server) fields(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, rules.Fields())
}

type ruleWithStats struct {
	store.StoredRule
	Stats store.RuleStats `json:"stats"`
}

func (s *Server) listRules(w http.ResponseWriter, r *http.Request) {
	rs, err := s.Store.Rules(r.Context())
	if err != nil {
		s.internal(w, err)
		return
	}
	stats, err := s.Store.Stats(r.Context())
	if err != nil {
		s.internal(w, err)
		return
	}
	out := make([]ruleWithStats, len(rs))
	for i, x := range rs {
		out[i] = ruleWithStats{x, stats[x.ID]}
	}
	writeJSON(w, http.StatusOK, out)
}

var slugRe = regexp.MustCompile(`[^a-z0-9]+`)

func newID(name string) string {
	slug := strings.Trim(slugRe.ReplaceAllString(strings.ToLower(name), "-"), "-")
	if len(slug) > 24 {
		slug = strings.TrimRight(slug[:24], "-")
	}
	b := make([]byte, 3)
	rand.Read(b)
	if slug == "" {
		return hex.EncodeToString(b)
	}
	return slug + "-" + hex.EncodeToString(b)
}

func validate(rule *rules.Rule, lib *rules.Library) error {
	rule.Name = strings.TrimSpace(rule.Name)
	if rule.Name == "" {
		return errors.New("name is required")
	}
	if _, err := rules.CompileWith(*rule, lib); err != nil {
		return err
	}
	if rule.Notify.Priority != 0 {
		rule.Notify.Priority = rules.NormalizePriority(rule.Notify.Priority)
	}
	return nil
}

func (s *Server) save(ctx context.Context, w http.ResponseWriter, rule rules.Rule, code int) {
	lib, err := s.Store.Library(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	if err := validate(&rule, lib); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Store.SaveRule(ctx, rule); err != nil {
		s.internal(w, err)
		return
	}
	if err := s.Monitor.LoadRules(ctx); err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, code, rule)
}

func (s *Server) createRule(w http.ResponseWriter, r *http.Request) {
	var rule rules.Rule
	if !readJSON(w, r, &rule) {
		return
	}
	rule.ID = newID(rule.Name)
	s.save(r.Context(), w, rule, http.StatusCreated)
}

func (s *Server) updateRule(w http.ResponseWriter, r *http.Request) {
	var rule rules.Rule
	if !readJSON(w, r, &rule) {
		return
	}
	rule.ID = r.PathValue("id")
	rs, err := s.Store.Rules(r.Context())
	if err != nil {
		s.internal(w, err)
		return
	}
	found := false
	for _, x := range rs {
		found = found || x.ID == rule.ID
	}
	if !found {
		writeErr(w, http.StatusNotFound, "no such rule")
		return
	}
	s.save(r.Context(), w, rule, http.StatusOK)
}

func (s *Server) deleteRule(w http.ResponseWriter, r *http.Request) {
	err := s.Store.DeleteRule(r.Context(), r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "no such rule")
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if err := s.Monitor.LoadRules(r.Context()); err != nil {
		s.internal(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) testRule(w http.ResponseWriter, r *http.Request) {
	var rule rules.Rule
	if !readJSON(w, r, &rule) {
		return
	}
	rule.ID = "test"
	lib, err := s.Store.Library(r.Context())
	if err != nil {
		s.internal(w, err)
		return
	}
	c, err := rules.CompileWith(rule, lib)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	matches, checked := s.Monitor.Test(c)
	writeJSON(w, http.StatusOK, map[string]any{"matches": matches, "checked": checked})
}

// Export is the backup format: rules plus the library items they use (and the rest).
type Export struct {
	Version int          `json:"version"`
	Rules   []rules.Rule `json:"rules"`
	Areas   []store.Area `json:"areas"`
	Lists   []store.List `json:"lists"`
}

func (s *Server) export(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	rs, err := s.Store.Rules(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	areas, err := s.Store.Areas(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	lists, err := s.Store.Lists(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	out := Export{Version: 2, Rules: make([]rules.Rule, len(rs)), Areas: areas, Lists: lists}
	for i, x := range rs {
		out.Rules[i] = x.Rule
	}
	w.Header().Set("Content-Disposition", `attachment; filename="sky-alert-backup.json"`)
	writeJSON(w, http.StatusOK, out)
}

// ParseImport reads a backup: the current format, or a plain JSON list of rules (the
// first export format, and rules.example.json).
func ParseImport(data []byte) (*Export, error) {
	trimmed := strings.TrimSpace(string(data))
	if strings.HasPrefix(trimmed, "[") {
		var rs []rules.Rule
		if err := json.Unmarshal(data, &rs); err != nil {
			return nil, err
		}
		return &Export{Rules: rs}, nil
	}
	var e Export
	if err := json.Unmarshal(data, &e); err != nil {
		return nil, err
	}
	return &e, nil
}

func (s *Server) importRules(w http.ResponseWriter, r *http.Request) {
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 8<<20))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	e, err := ParseImport(data)
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid backup file: "+err.Error())
		return
	}
	if err := Import(r.Context(), s.Store, e); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Monitor.LoadRules(r.Context()); err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]int{"rules": len(e.Rules), "areas": len(e.Areas), "lists": len(e.Lists)})
}

// Import validates everything first (rules against the library as it will be after the
// import) and then saves it. Items with an id that already exists replace it; items
// without an id get a new one.
func Import(ctx context.Context, st *store.Store, e *Export) error {
	lib, err := st.Library(ctx)
	if err != nil {
		return err
	}
	for i := range e.Areas {
		a := &e.Areas[i]
		if err := cleanArea(a); err != nil {
			return fmt.Errorf("area %d: %w", i+1, err)
		}
		if a.ID == "" {
			a.ID = newID(a.Name)
		}
		lib.Areas[a.ID] = a.Region
	}
	for i := range e.Lists {
		l := &e.Lists[i]
		if err := cleanList(l); err != nil {
			return fmt.Errorf("list %d: %w", i+1, err)
		}
		if l.ID == "" {
			l.ID = newID(l.Name)
		}
		lib.Lists[l.ID] = l.Values
	}
	seen := map[string]bool{}
	for i := range e.Rules {
		rs := &e.Rules[i]
		if rs.ID == "" {
			rs.ID = newID(rs.Name)
		}
		if seen[rs.ID] {
			return errors.New("duplicate rule id " + rs.ID)
		}
		seen[rs.ID] = true
		if err := validate(rs, lib); err != nil {
			return fmt.Errorf("rule %d: %w", i+1, err)
		}
	}
	for _, a := range e.Areas {
		if err := st.SaveArea(ctx, a); err != nil {
			return err
		}
	}
	for _, l := range e.Lists {
		if err := st.SaveList(ctx, l); err != nil {
			return err
		}
	}
	for _, x := range e.Rules {
		if err := st.SaveRule(ctx, x); err != nil {
			return err
		}
	}
	return nil
}

func (s *Server) alerts(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	before, _ := strconv.ParseInt(q.Get("before"), 10, 64)
	limit, _ := strconv.Atoi(q.Get("limit"))
	as, err := s.Store.Alerts(r.Context(), q.Get("rule"), before, limit)
	if err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, as)
}

func (s *Server) aircraft(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.Monitor.Aircraft())
}

func (s *Server) testNotify(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	if err := s.Monitor.SendTest(ctx); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"sent": true})
}

// spa serves the built UI, and index.html for any path that isn't a file so client-side
// routes survive a reload.
func (s *Server) spa() http.Handler {
	files := http.FileServerFS(s.UI)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p := strings.TrimPrefix(r.URL.Path, "/")
		if p != "" {
			if f, err := s.UI.Open(p); err == nil {
				f.Close()
				if strings.HasPrefix(p, "assets/") {
					w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
				}
				files.ServeHTTP(w, r)
				return
			}
		}
		if p != "" && (strings.HasPrefix(p, "assets/") || strings.Contains(path.Base(p), ".")) {
			http.NotFound(w, r) // a missing file, not a client-side route
			return
		}
		index, err := fs.ReadFile(s.UI, "index.html")
		if err != nil {
			http.Error(w, "UI not built: run npm run build in web/", http.StatusNotFound)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-cache")
		w.Write(index)
	})
}
