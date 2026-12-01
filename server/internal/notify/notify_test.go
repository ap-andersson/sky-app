package notify

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/ap-andersson/sky-alert/internal/aircraft"
	"github.com/ap-andersson/sky-alert/internal/engine"
	"github.com/ap-andersson/sky-alert/internal/rules"
)

func TestNtfySend(t *testing.T) {
	var got Message
	var auth string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		auth = r.Header.Get("Authorization")
		json.NewDecoder(r.Body).Decode(&got)
		if got.Topic == "forbidden" {
			http.Error(w, `{"code":40301,"error":"forbidden"}`, http.StatusForbidden)
		}
	}))
	defer srv.Close()

	n := &Ntfy{BaseURL: srv.URL, Token: "tk_test"}
	if err := n.Send(context.Background(), Message{Topic: "sky-alert", Title: "Åre ✈", Message: "hi"}); err != nil {
		t.Fatal(err)
	}
	if auth != "Bearer tk_test" || got.Title != "Åre ✈" {
		t.Errorf("got auth %q, message %+v", auth, got)
	}
	err := n.Send(context.Background(), Message{Topic: "forbidden"})
	if err == nil || !strings.Contains(err.Error(), "403") {
		t.Errorf("want 403 error, got %v", err)
	}
}

func fp(f float64) *float64 { return &f }

func TestFormat(t *testing.T) {
	r, err := rules.Compile(rules.Rule{ID: "mil", Name: "Military",
		Match:  rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}},
		Notify: rules.Notify{Priority: 4, Tags: []string{"airplane"}}})
	if err != nil {
		t.Fatal(err)
	}
	a := aircraft.Aircraft{Hex: "4ab123", Reg: "84-0001", TypeCode: "C130", Desc: "LOCKHEED C-130 Hercules",
		Flight: "SVF881", AltBaro: fp(3500), GS: fp(250), Squawk: "7700", Emergency: "general",
		Lat: fp(58.5), Lon: fp(15.6), Source: "mlat"}
	ctx := &rules.Ctx{A: &a, Home: &rules.LatLon{Lat: 58.4, Lon: 15.6}}
	m := Format(engine.Event{Rule: r, Aircraft: a, Ctx: ctx}, "sky-alert", "https://adsb.example/")
	want := "LOCKHEED C-130 Hercules (C130)\n84-0001\n3500 ft · 250 kt · sq 7700 · EMERGENCY GENERAL · mlat"
	if m.Title != "SVF881 (Military)" || m.Message != want || m.Priority != 4 || m.Topic != "sky-alert" ||
		m.Click != "https://adsb.example/?icao=4ab123" {
		t.Errorf("got %+v\nmessage:\n%s", m, m.Message)
	}
}

func TestThrottle(t *testing.T) {
	th := &Throttle{Max: 2, Window: time.Minute, Topic: "t"}
	t0 := time.Now()
	msgs := []Message{{Title: "a"}, {Title: "b"}, {Title: "c"}, {Title: "d"}}
	if out := th.Admit(t0, msgs); len(out) != 2 || th.Pending() != 2 {
		t.Fatalf("got %d out, %d pending", len(out), th.Pending())
	}
	if out := th.Admit(t0.Add(30*time.Second), nil); len(out) != 0 {
		t.Fatalf("window still full, got %d", len(out))
	}
	out := th.Admit(t0.Add(61*time.Second), []Message{{Title: "e"}})
	if len(out) != 2 || !strings.Contains(out[0].Title, "2 more") || out[1].Title != "e" || th.Pending() != 0 {
		t.Fatalf("got %+v, pending %d", out, th.Pending())
	}
}

func TestFormatRoute(t *testing.T) {
	r, err := rules.Compile(rules.Rule{ID: "x", Match: rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}}})
	if err != nil {
		t.Fatal(err)
	}
	a := aircraft.Aircraft{Hex: "4ac9e1", Flight: "SAS123", Route: &aircraft.Route{Airports: []aircraft.Airport{
		{ICAO: "ESSA", IATA: "ARN", Location: "Stockholm"}, {ICAO: "EKCH", Location: "Copenhagen"}}}}
	m := Format(engine.Event{Rule: r, Aircraft: a, Ctx: &rules.Ctx{A: &a}}, "t", "")
	if want := "?? Stockholm ARN → Copenhagen EKCH"; m.Message != want || m.Title != "SAS123" {
		t.Errorf("title %q, message:\n%s\nwant:\n%s", m.Title, m.Message, want)
	}
}

func TestFormatRegWhenNoCallsign(t *testing.T) {
	r, err := rules.Compile(rules.Rule{ID: "x", Name: "Sb", Match: rules.Node{Op: "all", Items: []rules.Node{{Field: "military", Cmp: "is"}}}})
	if err != nil {
		t.Fatal(err)
	}
	a := aircraft.Aircraft{Hex: "4a81f4", Reg: "100008", TypeCode: "SF34", Desc: "SAAB 340", GS: fp(11), OnGround: true}
	m := Format(engine.Event{Rule: r, Aircraft: a, Ctx: &rules.Ctx{A: &a}}, "t", "")
	if want := "SAAB 340 (SF34)\non ground · 11 kt"; m.Title != "100008 (Sb)" || m.Message != want {
		t.Errorf("title %q, message:\n%s", m.Title, m.Message)
	}
}
