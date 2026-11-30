package notify

import (
	"fmt"
	"math"
	"net/url"
	"strings"
	"time"

	"github.com/ap-andersson/sky-alert/internal/aircraft"
	"github.com/ap-andersson/sky-alert/internal/engine"
)

// Format turns an event into a notification. linkBase is the tar1090 URL the
// notification opens (e.g. https://adsb.andynet.se/).
func Format(ev engine.Event, defaultTopic, linkBase string) Message {
	a := ev.Aircraft
	r := ev.Rule

	ident := firstNonEmpty(a.Reg, a.Callsign(), strings.ToUpper(a.Hex))
	title := ident
	if r.Name != "" && !strings.EqualFold(r.Name, ident) {
		title = r.Name + ": " + ident
	}

	var lines []string
	if a.Desc != "" && a.TypeCode != "" {
		lines = append(lines, fmt.Sprintf("%s (%s)", a.Desc, a.TypeCode))
	} else if s := firstNonEmpty(a.Desc, a.TypeCode); s != "" {
		lines = append(lines, s)
	}
	lines = append(lines, join(" · ", a.Reg, a.Callsign(), strings.ToUpper(a.Hex)))
	if s := routeLine(a.Route); s != "" {
		lines = append(lines, s)
	}

	var info []string
	switch {
	case a.OnGround:
		info = append(info, "on ground")
	case a.AltBaro != nil:
		info = append(info, fmt.Sprintf("%.0f ft", *a.AltBaro))
	}
	if a.GS != nil {
		info = append(info, fmt.Sprintf("%.0f kt", *a.GS))
	}
	if a.Squawk != "" {
		info = append(info, "sq "+a.Squawk)
	}
	if a.Emergency != "" && a.Emergency != "none" {
		info = append(info, "EMERGENCY "+strings.ToUpper(a.Emergency))
	}
	if d, ok := ev.Ctx.DistanceKm(); ok {
		s := fmt.Sprintf("%.0f km", d)
		if b, ok := ev.Ctx.BearingDeg(); ok {
			s += " " + compass(b)
		}
		info = append(info, s)
	}
	if a.Source == "mlat" || strings.HasPrefix(a.Source, "tisb") {
		info = append(info, a.Source)
	}
	if len(info) > 0 {
		lines = append(lines, strings.Join(info, " · "))
	}

	topic := r.Notify.Topic
	if topic == "" {
		topic = defaultTopic
	}
	m := Message{
		Topic:    topic,
		Title:    title,
		Message:  strings.Join(lines, "\n"),
		Priority: r.Priority,
		Tags:     r.Notify.Tags,
		Owner:    r.Owner,
		Hex:      a.Hex,
		Type:     a.TypeCode,
		RuleID:   r.ID,
		State:    "live",
	}
	if linkBase != "" {
		m.Click = strings.TrimRight(linkBase, "/") + "/?icao=" + url.QueryEscape(a.Hex)
	}
	return m
}

// Gone and Unmatched are the states a sent notification is marked with when its aircraft
// is no longer heard, or is still heard but no longer matches the rule.
const (
	Gone      = "Out of range"
	Unmatched = "No longer matching"
)

// Mark turns a notification into its marked version: the state in front of the title, a
// matching emoji tag instead of the rule's tags, and when it happened.
func Mark(m Message, state string, at time.Time) Message {
	m.Title = state + " · " + m.Title
	if state == Gone {
		m.Tags = []string{"no_entry_sign"}
	} else {
		m.Tags = []string{"white_circle"}
	}
	when := "Last seen "
	if state == Unmatched {
		when = "Stopped matching "
	}
	m.Message = when + at.Format("15:04") + "\n" + m.Message
	m.Update = true
	if state == Gone {
		m.State = "gone"
	} else {
		m.State = "unmatched"
	}
	return m
}

// routeLine is "Gothenburg GOT → Helsinki HEL", with "??" in front when the route API
// does not find the route plausible for the aircraft's position.
func routeLine(r *aircraft.Route) string {
	if r == nil || len(r.Airports) == 0 {
		return ""
	}
	stops := make([]string, len(r.Airports))
	for i, ap := range r.Airports {
		stops[i] = join(" ", ap.Location, firstNonEmpty(ap.IATA, ap.ICAO))
	}
	s := strings.Join(stops, " → ")
	if !r.Plausible {
		s = "?? " + s
	}
	return s
}

func firstNonEmpty(ss ...string) string {
	for _, s := range ss {
		if s != "" {
			return s
		}
	}
	return ""
}

func join(sep string, ss ...string) string {
	var out []string
	for _, s := range ss {
		if s != "" {
			out = append(out, s)
		}
	}
	return strings.Join(out, sep)
}

func compass(deg float64) string {
	dirs := []string{"N", "NE", "E", "SE", "S", "SW", "W", "NW"}
	return dirs[int(math.Round(deg/45))%8]
}
