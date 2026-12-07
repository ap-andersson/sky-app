package notify

import (
	"fmt"
	"strings"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/engine"
)

// Format turns an event into a notification.
func Format(ev engine.Event) Message {
	a := ev.Aircraft
	r := ev.Rule

	// Title: who it is, then which rule, e.g. "KLM1245 (To/from Linköping)". The callsign
	// is what's on the radio; the registration stands in when there's none.
	ident := firstNonEmpty(a.Callsign(), a.Reg, strings.ToUpper(a.Hex))
	title := ident
	if r.Name != "" && !strings.EqualFold(r.Name, ident) {
		title = ident + " (" + r.Name + ")"
	}

	// Body: the aircraft (type, and the registration when the title shows the callsign),
	// the route, then numbers.
	var lines []string
	var plane []string
	if a.Desc != "" && a.TypeCode != "" {
		plane = append(plane, fmt.Sprintf("%s (%s)", a.Desc, a.TypeCode))
	} else if s := firstNonEmpty(a.Desc, a.TypeCode); s != "" {
		plane = append(plane, s)
	}
	if a.Reg != "" && a.Reg != ident {
		plane = append(plane, a.Reg)
	}
	if len(plane) > 0 {
		lines = append(lines, strings.Join(plane, " · "))
	}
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
	if a.Emergency != "" && a.Emergency != "none" {
		info = append(info, "EMERGENCY "+strings.ToUpper(a.Emergency))
	}
	if a.Source == "mlat" || strings.HasPrefix(a.Source, "tisb") {
		info = append(info, a.Source)
	}
	if len(info) > 0 {
		lines = append(lines, strings.Join(info, " · "))
	}

	var pos *Position
	if a.Lat != nil && a.Lon != nil {
		pos = &Position{Lat: *a.Lat, Lon: *a.Lon, Track: a.Track, Ground: a.OnGround}
		if a.AltBaro != nil && !a.OnGround {
			ft := int(*a.AltBaro)
			pos.Alt = &ft
		}
	}

	return Message{
		Pos:      pos,
		Title:    title,
		Message:  strings.Join(lines, "\n"),
		Priority: r.Priority,
		Owner:    r.Owner,
		Hex:      a.Hex,
		Type:     a.TypeCode,
		RuleID:   r.ID,
		State:    "live",
	}
}

// MarkGone turns a notification into its out-of-range version: the state (shown as a red
// dot in front of the title, see [PayloadOf]) and, last, when the aircraft was last heard.
func MarkGone(m Message, at time.Time) Message {
	m.Message = strings.TrimSpace(m.Message + "\nLast seen " + at.Format("15:04"))
	m.Update = true
	m.State = "gone"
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
