// Package rules defines alert rules and evaluates them against aircraft.
//
// A rule's match is a tree. A group is "all" (AND) or "any" (OR), can be negated with
// "not", and holds conditions and further groups:
//
//	{"op": "all", "items": [
//	  {"field": "type", "cmp": "in", "value": ["A400", "C130"]},
//	  {"op": "any", "items": [
//	    {"field": "squawk", "cmp": "in", "value": ["7500", "7600", "7700"]},
//	    {"field": "alt", "cmp": "lt", "value": 1000}
//	  ]}
//	]}
//
// A condition on a value the feed does not have never matches (unless it is an "exists"
// test). Under a "not" it therefore does match.
package rules

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// MaxDepth is how deeply groups may nest, counting the root group.
const MaxDepth = 4

// Node is a group (Op set) or a condition (Field set).
type Node struct {
	Op    string `json:"op,omitempty"` // "all" or "any"
	Not   bool   `json:"not,omitempty"`
	Items []Node `json:"items,omitempty"`

	Field string          `json:"field,omitempty"`
	Cmp   string          `json:"cmp,omitempty"`
	Value json.RawMessage `json:"value,omitempty"`
	List  string          `json:"list,omitempty"` // id of a saved list, instead of Value
}

// Mode decides when a matching aircraft causes a notification.
type Mode string

const (
	// ModeSighting notifies once when an aircraft starts matching, and re-arms after it
	// has not matched (or not been seen) for Rearm.
	ModeSighting Mode = "sighting"
	// ModeTransition notifies every time the match goes from false to true, at most once per
	// Cooldown. Meant for squawk and emergency rules.
	ModeTransition Mode = "transition"
)

// Notify holds a rule's notification settings.
type Notify struct {
	Topic           string   `json:"topic,omitempty"`    // overrides the default topic
	Priority        int      `json:"priority,omitempty"` // ntfy priority: 2 low, 3 default, 4 high
	Tags            []string `json:"tags,omitempty"`     // ntfy tags/emoji shortcodes
	Mode            Mode     `json:"mode,omitempty"`     // default sighting
	RearmMinutes    int      `json:"rearm_minutes,omitempty"`
	CooldownSeconds int      `json:"cooldown_seconds,omitempty"`
}

// Rule is one alert rule as stored and edited.
type Rule struct {
	ID      string  `json:"id"`
	Name    string  `json:"name"`
	Enabled *bool   `json:"enabled,omitempty"` // default true
	Region  *Region `json:"region,omitempty"`  // drawn area; nil and no Area: anywhere
	Area    string  `json:"area,omitempty"`    // id of a saved area in the library (instead of Region)
	Match   Node    `json:"match"`
	Notify  Notify  `json:"notify"`
	// Owner is the hash of the sync key the rule belongs to (sky-app, D14), or "" for a
	// web rule made in this UI. Never sent to clients.
	Owner string `json:"-"`
}

// IsEnabled reports whether the rule is on; rules are on unless explicitly disabled.
func (r *Rule) IsEnabled() bool { return r.Enabled == nil || *r.Enabled }

// Compiled is a validated rule, ready to evaluate.
type Compiled struct {
	Rule
	Mode     Mode
	Rearm    time.Duration
	Cooldown time.Duration
	Priority int
	match    matcher
	inRegion func(lat, lon float64) bool // nil: anywhere
}

// Matches reports whether the aircraft in ctx matches the rule: inside its region (if
// it has one) and matching its conditions.
func (c *Compiled) Matches(ctx *Ctx) bool {
	if c.inRegion != nil {
		a := ctx.A
		if a.Lat == nil || a.Lon == nil || !c.inRegion(*a.Lat, *a.Lon) {
			return false
		}
	}
	return c.match(ctx)
}

// Library holds saved areas and lists that rules refer to by id (decision D13: rules
// link to them, so editing one changes every rule using it).
type Library struct {
	Areas map[string]Region
	Lists map[string][]string
}

// Compile validates a rule that uses no library items.
func Compile(r Rule) (*Compiled, error) { return CompileWith(r, nil) }

// CompileWith validates a rule, resolving saved areas and lists from lib, and prepares
// it for evaluation. The result does not change when lib is changed later: compile again.
func CompileWith(r Rule, lib *Library) (*Compiled, error) {
	if strings.TrimSpace(r.ID) == "" {
		return nil, fmt.Errorf("rule %q: id is required", r.Name)
	}
	m, err := compileNode(&r.Match, "match", 1, lib)
	if err != nil {
		return nil, fmt.Errorf("rule %q: %w", r.ID, err)
	}
	if r.Match.Op == "" {
		return nil, fmt.Errorf("rule %q: match must be a group (op \"all\" or \"any\")", r.ID)
	}
	c := &Compiled{Rule: r, match: m, Mode: r.Notify.Mode, Priority: r.Notify.Priority}
	region := r.Region
	if r.Area != "" {
		if r.Region != nil {
			return nil, fmt.Errorf("rule %q: has both a saved area and a drawn region", r.ID)
		}
		a, ok := lookupArea(lib, r.Area)
		if !ok {
			return nil, fmt.Errorf("rule %q: unknown saved area %q", r.ID, r.Area)
		}
		region = &a
	}
	if region != nil {
		if c.inRegion, err = compileRegion(region); err != nil {
			return nil, fmt.Errorf("rule %q: %w", r.ID, err)
		}
	}
	switch c.Mode {
	case "":
		c.Mode = ModeSighting
	case ModeSighting, ModeTransition:
	default:
		return nil, fmt.Errorf("rule %q: unknown mode %q", r.ID, c.Mode)
	}
	if c.Priority < 0 || c.Priority > 5 {
		return nil, fmt.Errorf("rule %q: priority must be 2 (low), 3 (default) or 4 (high)", r.ID)
	}
	c.Priority = NormalizePriority(c.Priority)
	if r.Notify.RearmMinutes < 0 || r.Notify.CooldownSeconds < 0 {
		return nil, fmt.Errorf("rule %q: rearm and cooldown cannot be negative", r.ID)
	}
	c.Rearm = time.Duration(r.Notify.RearmMinutes) * time.Minute
	if c.Rearm == 0 {
		c.Rearm = 30 * time.Minute
	}
	c.Cooldown = time.Duration(r.Notify.CooldownSeconds) * time.Second
	if c.Cooldown == 0 {
		c.Cooldown = 60 * time.Second
	}
	return c, nil
}

func lookupArea(lib *Library, id string) (Region, bool) {
	if lib == nil {
		return Region{}, false
	}
	a, ok := lib.Areas[id]
	return a, ok
}

// Refs returns the ids of the saved area and lists a rule uses.
func (r *Rule) Refs() (area string, lists []string) {
	var walk func(n *Node)
	walk = func(n *Node) {
		if n.List != "" {
			lists = append(lists, n.List)
		}
		for i := range n.Items {
			walk(&n.Items[i])
		}
	}
	walk(&r.Match)
	return r.Area, lists
}

// CompileAll compiles every enabled rule and checks that ids are unique.
func CompileAll(rs []Rule) ([]*Compiled, error) { return CompileAllWith(rs, nil) }

// CompileAllWith is CompileAll with a library.
func CompileAllWith(rs []Rule, lib *Library) ([]*Compiled, error) {
	seen := map[string]bool{}
	var out []*Compiled
	for _, r := range rs {
		if seen[r.ID] {
			return nil, fmt.Errorf("duplicate rule id %q", r.ID)
		}
		seen[r.ID] = true
		c, err := CompileWith(r, lib)
		if err != nil {
			return nil, err
		}
		if r.IsEnabled() {
			out = append(out, c)
		}
	}
	return out, nil
}

func compileNode(n *Node, path string, depth int, lib *Library) (matcher, error) {
	if n.Op != "" {
		if n.Field != "" || n.Cmp != "" || len(n.Value) > 0 || n.List != "" {
			return nil, fmt.Errorf("%s: a node is either a group (op) or a condition (field), not both", path)
		}
		if depth > MaxDepth {
			return nil, fmt.Errorf("%s: groups nested deeper than %d levels", path, MaxDepth)
		}
		if len(n.Items) == 0 {
			return nil, fmt.Errorf("%s: group has no items", path)
		}
		ms := make([]matcher, len(n.Items))
		for i := range n.Items {
			m, err := compileNode(&n.Items[i], fmt.Sprintf("%s.items[%d]", path, i), depth+1, lib)
			if err != nil {
				return nil, err
			}
			ms[i] = m
		}
		var m matcher
		switch n.Op {
		case "all":
			m = func(c *Ctx) bool {
				for _, x := range ms {
					if !x(c) {
						return false
					}
				}
				return true
			}
		case "any":
			m = func(c *Ctx) bool {
				for _, x := range ms {
					if x(c) {
						return true
					}
				}
				return false
			}
		default:
			return nil, fmt.Errorf("%s: op must be \"all\" or \"any\", not %q", path, n.Op)
		}
		return negate(m, n.Not), nil
	}
	if n.Field == "" {
		return nil, fmt.Errorf("%s: node has neither op nor field", path)
	}
	if len(n.Items) > 0 {
		return nil, fmt.Errorf("%s: a condition cannot have items", path)
	}
	m, err := compileCondition(n, lib)
	if err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	return negate(m, n.Not), nil
}

func negate(m matcher, not bool) matcher {
	if !not {
		return m
	}
	return func(c *Ctx) bool { return !m(c) }
}

// The three priorities a rule can have, as ntfy priorities. Low rules' notifications are
// deleted when the aircraft is gone; default and high ones are marked instead.
const (
	PriorityLow     = 2
	PriorityDefault = 3
	PriorityHigh    = 4
)

// NormalizePriority maps any ntfy priority (0 meaning unset) onto the three levels, so
// rules saved with the older five levels keep working: 1 becomes low and 5 high.
func NormalizePriority(p int) int {
	switch {
	case p == 0 || p == PriorityDefault:
		return PriorityDefault
	case p < PriorityDefault:
		return PriorityLow
	default:
		return PriorityHigh
	}
}
