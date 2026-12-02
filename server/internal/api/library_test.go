package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"testing/fstest"

	"github.com/ap-andersson/sky-alert/internal/monitor"
	"github.com/ap-andersson/sky-alert/internal/store"
)

func newTestServer(t *testing.T) (http.Handler, *store.Store) {
	t.Helper()
	st, err := store.Open(filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	mon := monitor.New(monitor.Config{}, nil, st)
	return (&Server{Store: st, Monitor: mon, UI: fstest.MapFS{}}).Handler(), st
}

func do(t *testing.T, h http.Handler, method, path, body string) (int, map[string]any) {
	t.Helper()
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var out map[string]any
	json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out
}

func TestLibraryAPI(t *testing.T) {
	h, _ := newTestServer(t)

	code, l := do(t, h, "POST", "/api/lists", `{"name":"Gov callsigns","values":["SVF.*"," ","SVF.*","POLIS.*"]}`)
	if code != 201 {
		t.Fatalf("create list: %d %v", code, l)
	}
	listID := l["id"].(string)
	if vals := l["values"].([]any); len(vals) != 2 {
		t.Errorf("values not cleaned: %v", vals)
	}
	code, a := do(t, h, "POST", "/api/areas", `{"name":"Linköping","region":{"type":"circle","center":[58.4,15.6],"radius_km":30}}`)
	if code != 201 {
		t.Fatalf("create area: %d %v", code, a)
	}
	areaID := a["id"].(string)
	if code, out := do(t, h, "POST", "/api/areas", `{"name":"Bad","region":{"type":"circle","radius_km":3}}`); code != 400 {
		t.Errorf("invalid area accepted: %d %v", code, out)
	}

	rule := `{"name":"Gov near","area":"` + areaID + `","match":{"op":"all","items":[{"field":"callsign","cmp":"regex","list":"` + listID + `"}]}}`
	if code, out := do(t, h, "POST", "/api/rules", rule); code != 201 {
		t.Fatalf("create rule: %d %v", code, out)
	}
	if code, out := do(t, h, "POST", "/api/rules", `{"name":"x","area":"nope","match":{"op":"all","items":[{"field":"military","cmp":"is"}]}}`); code != 400 {
		t.Errorf("rule with unknown area accepted: %d %v", code, out)
	}

	// The list is used as regex, so an invalid pattern must be refused.
	if code, out := do(t, h, "PUT", "/api/lists/"+listID, `{"name":"Gov callsigns","values":["("]}`); code != 400 || !strings.Contains(out["error"].(string), "Gov near") {
		t.Errorf("breaking list change accepted: %d %v", code, out)
	}
	if code, out := do(t, h, "PUT", "/api/lists/"+listID, `{"name":"Gov callsigns","values":["SVF.*","POLIS.*","SWEPOL.*"]}`); code != 200 {
		t.Errorf("list update: %d %v", code, out)
	}

	// In use: deletes are refused and name the rule.
	for _, p := range []string{"/api/lists/" + listID, "/api/areas/" + areaID} {
		req := httptest.NewRequest("DELETE", p, nil)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != 409 || !strings.Contains(rec.Body.String(), "Gov near") {
			t.Errorf("DELETE %s: %d %s", p, rec.Code, rec.Body.String())
		}
	}

	code, lib := do(t, h, "GET", "/api/library", "")
	if code != 200 || len(lib["areas"].([]any)) != 1 || len(lib["lists"].([]any)) != 1 {
		t.Fatalf("library: %d %v", code, lib)
	}
	used := lib["lists"].([]any)[0].(map[string]any)["used_by"].([]any)
	if len(used) != 1 {
		t.Errorf("used_by: %v", used)
	}

	// Export, then import into an empty server: everything comes back and still links up.
	req := httptest.NewRequest("GET", "/api/export", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	backup := rec.Body.String()
	h2, st2 := newTestServer(t)
	if code, out := do(t, h2, "POST", "/api/import", backup); code != 200 {
		t.Fatalf("import: %d %v", code, out)
	}
	rs, _ := st2.Rules(t.Context())
	if len(rs) != 1 || rs[0].Area != areaID || rs[0].Match.Items[0].List != listID {
		t.Errorf("imported rule: %+v", rs)
	}
	// The old format (a bare list of rules) still imports.
	if code, out := do(t, h2, "POST", "/api/import", `[{"name":"Mil","match":{"op":"all","items":[{"field":"military","cmp":"is"}]}}]`); code != 200 {
		t.Errorf("old format import: %d %v", code, out)
	}
}
