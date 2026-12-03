package engine

import (
	"testing"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/rules"
)

func rule(t *testing.T, mode rules.Mode) *rules.Compiled {
	t.Helper()
	c, err := rules.Compile(rules.Rule{ID: "r", Name: "r",
		Match:  rules.Node{Op: "all", Items: []rules.Node{{Field: "squawk", Cmp: "eq", Value: []byte(`"7700"`)}}},
		Notify: rules.Notify{Mode: mode, RearmMinutes: 30, CooldownSeconds: 60}})
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func ac(squawk string, seen float64) []aircraft.Aircraft {
	return []aircraft.Aircraft{{Hex: "abc123", Squawk: squawk, Seen: seen}}
}

func run(e *Engine, r *rules.Compiled, at time.Duration, a []aircraft.Aircraft) int {
	t0 := time.Date(2026, 11, 28, 12, 0, 0, 0, time.UTC)
	return len(e.Evaluate(t0.Add(at), a, []*rules.Compiled{r}))
}

func TestSighting(t *testing.T) {
	r := rule(t, rules.ModeSighting)
	e := New(nil, time.Minute)
	steps := []struct {
		at   time.Duration
		a    []aircraft.Aircraft
		want int
	}{
		{0, ac("7700", 0), 1},
		{time.Second, ac("7700", 0), 0},        // still in view: no repeat
		{10 * time.Minute, ac("1000", 0), 0},   // stops matching
		{20 * time.Minute, ac("7700", 0), 0},   // back within 30 min of last match: still armed off
		{20*time.Minute + time.Second, nil, 0}, // gone
		{51 * time.Minute, ac("7700", 0), 1},   // back after >30 min: re-armed
		{52 * time.Minute, ac("7700", 120), 0}, // stale entry is ignored
		{90 * time.Minute, ac("7700", 0), 1},   // stale counted as gone
	}
	for i, s := range steps {
		if got := run(e, r, s.at, s.a); got != s.want {
			t.Errorf("step %d (%v): got %d events, want %d", i, s.at, got, s.want)
		}
	}
}

func TestTransition(t *testing.T) {
	r := rule(t, rules.ModeTransition)
	e := New(nil, time.Minute)
	steps := []struct {
		at   time.Duration
		a    []aircraft.Aircraft
		want int
	}{
		{0, ac("7700", 0), 1},
		{1 * time.Second, ac("7700", 0), 0},
		{2 * time.Second, ac("1000", 0), 0},
		{3 * time.Second, ac("7700", 0), 0}, // flapping within cooldown
		{5 * time.Minute, ac("1000", 0), 0},
		{6 * time.Minute, ac("7700", 0), 1}, // new transition after cooldown
	}
	for i, s := range steps {
		if got := run(e, r, s.at, s.a); got != s.want {
			t.Errorf("step %d (%v): got %d events, want %d", i, s.at, got, s.want)
		}
	}
}

func TestStateIsPruned(t *testing.T) {
	r := rule(t, rules.ModeSighting)
	e := New(nil, time.Minute)
	run(e, r, 0, ac("7700", 0))
	run(e, r, 31*time.Minute, nil)
	if e.Tracked() != 0 {
		t.Errorf("state not pruned: %d", e.Tracked())
	}
	run(e, r, 32*time.Minute, ac("7700", 0))
	e.Evaluate(time.Now(), nil, nil) // rule removed
	if e.Tracked() != 0 {
		t.Errorf("state for removed rule not pruned")
	}
}

func at(squawk string, lat, lon float64) []aircraft.Aircraft {
	return []aircraft.Aircraft{{Hex: "abc123", Squawk: squawk, Lat: &lat, Lon: &lon}}
}

func TestConfirm(t *testing.T) {
	r := rule(t, rules.ModeSighting)
	e := New(nil, time.Minute)
	e.Confirm, e.ConfirmPositions = 5*time.Second, 3
	s := time.Second
	steps := []struct {
		at   time.Duration
		a    []aircraft.Aircraft
		want int
	}{
		// A glitch: one position, matching for a moment, then gone.
		{0, at("7700", 58, 15), 0},
		{1 * s, at("7700", 58, 15), 0},
		{2 * s, at("1000", 58, 15), 0},
		// A real one: matches on and on, but the position doesn't move for a while.
		{10 * s, at("7700", 58, 15), 0},
		{16 * s, at("7700", 58, 15), 0}, // long enough, but only one position
		{17 * s, at("7700", 58.01, 15), 0},
		{18 * s, at("7700", 58.02, 15), 1}, // third position: confirmed
		{19 * s, at("7700", 58.03, 15), 0},
		// Out and back in within the re-arm time: no new notification, even once confirmed.
		{30 * s, at("1000", 58.04, 15), 0},
		{40 * s, at("7700", 58.05, 15), 0},
		{50 * s, at("7700", 58.06, 15), 0},
		{51 * s, at("7700", 58.07, 15), 0},
		{52 * s, nil, 0},
		// No position at all (squawk only): time is enough.
		{40 * time.Minute, ac("7700", 0), 0},
		{40*time.Minute + 4*s, ac("7700", 0), 0},
		{40*time.Minute + 5*s, ac("7700", 0), 1},
	}
	for i, st := range steps {
		if got := run(e, r, st.at, st.a); got != st.want {
			t.Errorf("step %d (%v): got %d events, want %d", i, st.at, got, st.want)
		}
	}
	// The glitch left nothing behind that would hold back a later alert.
	e2 := New(nil, time.Minute)
	e2.Confirm, e2.ConfirmPositions = 5*time.Second, 3
	run(e2, r, 0, at("7700", 58, 15))
	run(e2, r, s, nil)
	n := 0
	for i := 0; i <= 6; i++ {
		n += run(e2, r, time.Minute+time.Duration(i)*s, at("7700", 58+float64(i)/100, 15))
	}
	if n != 1 {
		t.Errorf("after a glitch: got %d events, want 1", n)
	}
}
