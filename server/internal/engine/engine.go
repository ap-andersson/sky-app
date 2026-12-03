// Package engine runs the rules over each snapshot and decides which matches to notify,
// so that one aircraft does not cause a notification on every poll.
package engine

import (
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
	"github.com/ap-andersson/sky-app/server/internal/rules"
)

// Event is a match that should be notified.
type Event struct {
	Rule     *rules.Compiled
	Aircraft aircraft.Aircraft
	Ctx      *rules.Ctx // for distance and bearing
	At       time.Time
}

type key struct{ rule, hex string }

type state struct {
	matched    bool      // matched on the previous evaluation
	lastMatch  time.Time // last evaluation it matched, once confirmed
	lastNotify time.Time

	// The current run of matches.
	runStart  time.Time
	positions int // distinct positions seen during the run
	lastLat   float64
	lastLon   float64
	confirmed bool // the run has lasted long enough to count
	due       bool // the run should notify once it is confirmed
}

// Engine keeps per (rule, aircraft) state in memory. A restart forgets it, so whatever
// matches at start-up is notified again.
//
// A match only counts once it has held for [Engine.Confirm] and over [Engine.ConfirmPositions]
// different positions, so a single bad position (a CPR or MLAT glitch, a jump into an area)
// doesn't notify. Aircraft without a position only need the time.
type Engine struct {
	Home             *rules.LatLon
	MaxSeen          time.Duration // ignore aircraft not heard from for longer than this
	Confirm          time.Duration // a match must hold this long before it counts
	ConfirmPositions int           // ... and over this many different positions

	states  map[key]*state
	matched map[key]bool // what matched on the last Evaluate
}

// New returns an engine. home may be nil.
func New(home *rules.LatLon, maxSeen time.Duration) *Engine {
	return &Engine{Home: home, MaxSeen: maxSeen, states: map[key]*state{}}
}

// Evaluate runs rs over the snapshot and returns what should be notified now.
func (e *Engine) Evaluate(now time.Time, ac []aircraft.Aircraft, rs []*rules.Compiled) []Event {
	var events []Event
	matchedNow := map[key]bool{}
	e.matched = matchedNow
	for i := range ac {
		a := &ac[i]
		if a.Hex == "" || (e.MaxSeen > 0 && a.Seen > e.MaxSeen.Seconds()) {
			continue
		}
		ctx := &rules.Ctx{A: a, Home: e.Home}
		for _, r := range rs {
			if !r.Matches(ctx) {
				continue
			}
			k := key{r.ID, a.Hex}
			matchedNow[k] = true
			st := e.states[k]
			if st == nil {
				st = &state{}
				e.states[k] = st
			}
			if !st.matched {
				// A new run: is it worth a notification once confirmed?
				st.runStart, st.positions, st.confirmed = now, 0, false
				switch r.Mode {
				case rules.ModeTransition:
					st.due = st.lastNotify.IsZero() || now.Sub(st.lastNotify) >= r.Cooldown
				default: // sighting
					st.due = st.lastMatch.IsZero() || now.Sub(st.lastMatch) > r.Rearm
				}
			}
			st.matched = true
			if a.Lat != nil && a.Lon != nil {
				if st.positions == 0 || *a.Lat != st.lastLat || *a.Lon != st.lastLon {
					st.positions++
					st.lastLat, st.lastLon = *a.Lat, *a.Lon
				}
			} else if st.positions < e.ConfirmPositions {
				st.positions = e.ConfirmPositions // no position to count
			}
			if !st.confirmed && now.Sub(st.runStart) >= e.Confirm && st.positions >= e.ConfirmPositions {
				st.confirmed = true
			}
			if !st.confirmed {
				continue
			}
			st.lastMatch = now
			if st.due {
				st.due = false
				st.lastNotify = now
				events = append(events, Event{Rule: r, Aircraft: *a, Ctx: ctx, At: now})
			}
		}
	}

	byID := map[string]*rules.Compiled{}
	for _, r := range rs {
		byID[r.ID] = r
	}
	for k, st := range e.states {
		if !matchedNow[k] {
			st.matched = false
		}
		r := byID[k.rule]
		if r == nil {
			delete(e.states, k) // rule removed or disabled
			continue
		}
		keep := r.Rearm
		if r.Cooldown > keep {
			keep = r.Cooldown
		}
		if !st.matched && now.Sub(st.lastMatch) > keep {
			delete(e.states, k)
		}
	}
	return events
}

// Matched tells whether the rule matched the aircraft on the last Evaluate.
func (e *Engine) Matched(ruleID, hex string) bool { return e.matched[key{ruleID, hex}] }

// Tracked is the number of (rule, aircraft) pairs in memory.
func (e *Engine) Tracked() int { return len(e.states) }
