package store

import (
	"context"
	"path/filepath"
	"testing"
	"time"

	"github.com/ap-andersson/sky-alert/internal/rules"
)

func TestRulesAndAlerts(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "t.db")
	s, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	off := false
	m := rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}}
	if err := s.SaveRule(ctx, rules.Rule{ID: "a", Name: "A", Match: m}); err != nil {
		t.Fatal(err)
	}
	if err := s.SaveRule(ctx, rules.Rule{ID: "b", Name: "B", Match: m, Enabled: &off, Notify: rules.Notify{Priority: 5}}); err != nil {
		t.Fatal(err)
	}
	c := [2]float64{58, 15}
	if err := s.SaveRule(ctx, rules.Rule{ID: "a", Name: "A2", Match: m, Region: &rules.Region{Type: "circle", Center: &c, RadiusKm: 20}}); err != nil {
		t.Fatal(err)
	}
	rs, err := s.Rules(ctx)
	if err != nil || len(rs) != 2 || rs[0].Name != "A2" || rs[0].Region == nil || rs[0].Region.RadiusKm != 20 || rs[1].Region != nil || rs[1].IsEnabled() || rs[1].Notify.Priority != 5 {
		t.Fatalf("got %+v, %v", rs, err)
	}

	id, err := s.AddAlert(ctx, Alert{At: time.Now(), RuleID: "a", RuleName: "A2", Hex: "abc", Title: "t", Message: "m", Delivery: "queued"})
	if err != nil {
		t.Fatal(err)
	}
	if err := s.SetDelivery(ctx, "sent", id); err != nil {
		t.Fatal(err)
	}
	as, err := s.Alerts(ctx, "", 0, 10)
	if err != nil || len(as) != 1 || as[0].Delivery != "sent" {
		t.Fatalf("got %+v, %v", as, err)
	}
	st, _ := s.Stats(ctx)
	if st["a"].Count != 1 {
		t.Errorf("stats: %+v", st)
	}
	if err := s.DeleteRule(ctx, "b"); err != nil {
		t.Fatal(err)
	}
	if err := s.DeleteRule(ctx, "b"); err != ErrNotFound {
		t.Errorf("want ErrNotFound, got %v", err)
	}
	s.Close()

	// Reopening keeps data and does not re-run migrations.
	s, err = Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	if rs, _ := s.Rules(ctx); len(rs) != 1 {
		t.Errorf("after reopen: %d rules", len(rs))
	}
}

func TestLibrary(t *testing.T) {
	ctx := context.Background()
	s, err := Open(filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	c := [2]float64{58.4, 15.6}
	if err := s.SaveArea(ctx, Area{ID: "lkp", Name: "Linköping", Region: rules.Region{Type: "circle", Center: &c, RadiusKm: 30}}); err != nil {
		t.Fatal(err)
	}
	if err := s.SaveList(ctx, List{ID: "mil", Name: "Military types", Values: []string{"A400", "C130"}}); err != nil {
		t.Fatal(err)
	}
	if err := s.SaveList(ctx, List{ID: "mil", Name: "Military types", Description: "more", Values: []string{"A400", "C130", "C17"}}); err != nil {
		t.Fatal(err)
	}
	lib, err := s.Library(ctx)
	if err != nil || lib.Areas["lkp"].RadiusKm != 30 || len(lib.Lists["mil"]) != 3 {
		t.Fatalf("library: %+v %v", lib, err)
	}
	if err := s.SaveRule(ctx, rules.Rule{ID: "r", Name: "R", Area: "lkp",
		Match: rules.Node{Op: "all", Items: []rules.Node{{Field: "type", Cmp: "eq", List: "mil"}}}}); err != nil {
		t.Fatal(err)
	}
	rs, _ := s.Rules(ctx)
	if len(rs) != 1 || rs[0].Area != "lkp" || rs[0].Match.Items[0].List != "mil" {
		t.Fatalf("rule refs not stored: %+v", rs)
	}
	if err := s.DeleteList(ctx, "mil"); err != nil {
		t.Fatal(err)
	}
	if err := s.DeleteArea(ctx, "nope"); err != ErrNotFound {
		t.Errorf("want ErrNotFound, got %v", err)
	}
}
