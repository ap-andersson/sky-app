package api

import (
	"net/http/httptest"
	"strings"
	"testing"
	"testing/fstest"
)

func TestStaticAndGuard(t *testing.T) {
	ui := fstest.MapFS{
		"index.html":      {Data: []byte("<html>app</html>")},
		"favicon.svg":     {Data: []byte("<svg/>")},
		"assets/index.js": {Data: []byte("js")},
	}
	h := (&Server{UI: ui}).Handler()
	cases := []struct {
		method, path, ctype string
		code                int
		body                string
	}{
		{"GET", "/", "", 200, "app"},
		{"GET", "/rules/some-id", "", 200, "app"},
		{"GET", "/favicon.svg", "", 200, "<svg/>"},
		{"GET", "/assets/index.js", "", 200, "js"},
		{"GET", "/assets/gone.js", "", 404, ""},
		{"GET", "/robots.txt", "", 404, ""},
		{"GET", "/api/nope", "", 404, "no such endpoint"},
		{"POST", "/api/rules", "text/plain", 415, "application/json"},
		{"POST", "/api/rules", "application/json", 400, "invalid JSON"},
	}
	for _, c := range cases {
		req := httptest.NewRequest(c.method, c.path, strings.NewReader(""))
		if c.ctype != "" {
			req.Header.Set("Content-Type", c.ctype)
		}
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != c.code || !strings.Contains(rec.Body.String(), c.body) {
			t.Errorf("%s %s: got %d %q, want %d containing %q", c.method, c.path, rec.Code, rec.Body.String(), c.code, c.body)
		}
	}
}

func TestNewID(t *testing.T) {
	id := newID("Military & Heavies: Över Sverige!!")
	if !strings.HasPrefix(id, "military-heavies-ver-sve") || len(id) > 24+7 {
		t.Errorf("got %q", id)
	}
	if id := newID("åäö"); len(id) != 6 {
		t.Errorf("name without ascii should give a bare random id, got %q", id)
	}
}
