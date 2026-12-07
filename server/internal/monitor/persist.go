package monitor

import (
	"context"
	"encoding/json"
	"log/slog"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/engine"
	"github.com/ap-andersson/sky-app/server/internal/notify"
)

// The monitor's state is saved to the store now and then and when it stops, and loaded
// when it starts, so a restart neither notifies again what was already notified nor
// loses track of the notifications on the phones (they still get updates and are marked
// out of range).

const (
	stateName = "monitor"
	// saveEvery bounds what a crash loses; a normal stop saves anyway.
	saveEvery = time.Minute
)

type savedState struct {
	Engine []engine.Saved `json:"engine"`
	Live   []savedNote    `json:"live"`
}

type savedNote struct {
	SequenceID string         `json:"id"`
	Rule       string         `json:"rule"`
	Hex        string         `json:"hex"`
	Msg        notify.Message `json:"msg"`
	State      liveState      `json:"state"`
	LastSent   time.Time      `json:"last_sent"`
	LastSeen   time.Time      `json:"last_seen"`
	Changed    time.Time      `json:"changed"`
}

// saveState writes the engine's and the live notifications' state to the store.
func (m *Monitor) saveState(ctx context.Context) {
	if m.store == nil {
		return
	}
	s := savedState{Engine: m.eng.Save()}
	for id, n := range m.live {
		msg := n.msg
		msg.AlertIDs = nil // history rows of the first send; done with
		s.Live = append(s.Live, savedNote{SequenceID: id, Rule: n.ruleID, Hex: n.hex, Msg: msg,
			State: n.state, LastSent: n.lastSent, LastSeen: n.lastSeen, Changed: n.changed})
	}
	data, err := json.Marshal(s)
	if err == nil {
		err = m.store.SaveState(ctx, stateName, data, time.Now())
	}
	if err != nil {
		slog.Error("saving state", "err", err)
	}
}

// restoreState loads what saveState wrote. Call it before the first poll.
func (m *Monitor) restoreState(ctx context.Context) {
	if m.store == nil {
		return
	}
	data, err := m.store.LoadState(ctx, stateName)
	if err != nil || data == nil {
		if err != nil {
			slog.Error("loading state", "err", err)
		}
		return
	}
	var s savedState
	if err := json.Unmarshal(data, &s); err != nil {
		slog.Error("loading state", "err", err)
		return
	}
	m.eng.Restore(s.Engine)
	for _, n := range s.Live {
		m.live[n.SequenceID] = &liveNote{ruleID: n.Rule, hex: n.Hex, msg: n.Msg, state: n.State,
			lastSent: n.LastSent, lastSeen: n.LastSeen, changed: n.Changed}
	}
	m.mu.Lock()
	m.liveCount = len(m.live)
	m.mu.Unlock()
	slog.Info("state restored", "tracked", len(s.Engine), "live", len(s.Live))
}
