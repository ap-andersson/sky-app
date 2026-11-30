package api

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"

	"github.com/ap-andersson/sky-alert/internal/rules"
	"github.com/ap-andersson/sky-alert/internal/store"
)

const maxListValues = 10000

// RuleRef names a rule that uses a library item.
type RuleRef struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

type areaOut struct {
	store.Area
	UsedBy []RuleRef `json:"used_by"`
}

type listOut struct {
	store.List
	UsedBy []RuleRef `json:"used_by"`
}

// usage maps library ids to the rules that use them.
func (s *Server) usage(ctx context.Context) (areas, lists map[string][]RuleRef, err error) {
	rs, err := s.Store.Rules(ctx)
	if err != nil {
		return nil, nil, err
	}
	areas, lists = map[string][]RuleRef{}, map[string][]RuleRef{}
	for _, r := range rs {
		ref := RuleRef{r.ID, r.Name}
		area, ls := r.Refs()
		if area != "" {
			areas[area] = append(areas[area], ref)
		}
		done := map[string]bool{}
		for _, l := range ls {
			if !done[l] {
				done[l] = true
				lists[l] = append(lists[l], ref)
			}
		}
	}
	return areas, lists, nil
}

func (s *Server) library(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	areas, err := s.Store.Areas(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	lists, err := s.Store.Lists(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	ua, ul, err := s.usage(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	out := struct {
		Areas []areaOut `json:"areas"`
		Lists []listOut `json:"lists"`
	}{[]areaOut{}, []listOut{}}
	for _, a := range areas {
		out.Areas = append(out.Areas, areaOut{a, nonNil(ua[a.ID])})
	}
	for _, l := range lists {
		out.Lists = append(out.Lists, listOut{l, nonNil(ul[l.ID])})
	}
	writeJSON(w, http.StatusOK, out)
}

func nonNil(r []RuleRef) []RuleRef {
	if r == nil {
		return []RuleRef{}
	}
	return r
}

func cleanArea(a *store.Area) error {
	a.Name = strings.TrimSpace(a.Name)
	if a.Name == "" {
		return errors.New("name is required")
	}
	return rules.ValidateRegion(&a.Region)
}

// cleanList trims values and drops empty lines and exact duplicates, keeping order.
func cleanList(l *store.List) error {
	l.Name = strings.TrimSpace(l.Name)
	l.Description = strings.TrimSpace(l.Description)
	if l.Name == "" {
		return errors.New("name is required")
	}
	seen := map[string]bool{}
	vals := []string{}
	for _, v := range l.Values {
		v = strings.TrimSpace(v)
		if v != "" && !seen[v] {
			seen[v] = true
			vals = append(vals, v)
		}
	}
	if len(vals) == 0 {
		return errors.New("a list needs at least one value")
	}
	if len(vals) > maxListValues {
		return fmt.Errorf("a list can have at most %d values", maxListValues)
	}
	l.Values = vals
	return nil
}

// checkRulesWith compiles every stored rule against lib, so a library change that would
// break a rule (say, a list used as regex getting an invalid pattern) is refused.
func (s *Server) checkRulesWith(ctx context.Context, lib *rules.Library) error {
	rs, err := s.Store.Rules(ctx)
	if err != nil {
		return err
	}
	for _, r := range rs {
		if _, err := rules.CompileWith(r.Rule, lib); err != nil {
			return fmt.Errorf("rule %q would break: %w", r.Name, err)
		}
	}
	return nil
}

func (s *Server) exists(ctx context.Context, areas bool, id string) (bool, error) {
	lib, err := s.Store.Library(ctx)
	if err != nil {
		return false, err
	}
	if areas {
		_, ok := lib.Areas[id]
		return ok, nil
	}
	_, ok := lib.Lists[id]
	return ok, nil
}

func (s *Server) saveArea(w http.ResponseWriter, r *http.Request, a store.Area, code int) {
	ctx := r.Context()
	if err := cleanArea(&a); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	lib, err := s.Store.Library(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	lib.Areas[a.ID] = a.Region
	if err := s.checkRulesWith(ctx, lib); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Store.SaveArea(ctx, a); err != nil {
		s.internal(w, err)
		return
	}
	if err := s.Monitor.LoadRules(ctx); err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, code, a)
}

func (s *Server) createArea(w http.ResponseWriter, r *http.Request) {
	var a store.Area
	if !readJSON(w, r, &a) {
		return
	}
	a.ID = newID(a.Name)
	s.saveArea(w, r, a, http.StatusCreated)
}

func (s *Server) updateArea(w http.ResponseWriter, r *http.Request) {
	var a store.Area
	if !readJSON(w, r, &a) {
		return
	}
	a.ID = r.PathValue("id")
	if ok, err := s.exists(r.Context(), true, a.ID); err != nil {
		s.internal(w, err)
		return
	} else if !ok {
		writeErr(w, http.StatusNotFound, "no such area")
		return
	}
	s.saveArea(w, r, a, http.StatusOK)
}

func (s *Server) saveList(w http.ResponseWriter, r *http.Request, l store.List, code int) {
	ctx := r.Context()
	if err := cleanList(&l); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	lib, err := s.Store.Library(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	lib.Lists[l.ID] = l.Values
	if err := s.checkRulesWith(ctx, lib); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Store.SaveList(ctx, l); err != nil {
		s.internal(w, err)
		return
	}
	if err := s.Monitor.LoadRules(ctx); err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, code, l)
}

func (s *Server) createList(w http.ResponseWriter, r *http.Request) {
	var l store.List
	if !readJSON(w, r, &l) {
		return
	}
	l.ID = newID(l.Name)
	s.saveList(w, r, l, http.StatusCreated)
}

func (s *Server) updateList(w http.ResponseWriter, r *http.Request) {
	var l store.List
	if !readJSON(w, r, &l) {
		return
	}
	l.ID = r.PathValue("id")
	if ok, err := s.exists(r.Context(), false, l.ID); err != nil {
		s.internal(w, err)
		return
	} else if !ok {
		writeErr(w, http.StatusNotFound, "no such list")
		return
	}
	s.saveList(w, r, l, http.StatusOK)
}

// deleteItem refuses to delete what a rule still uses (decision D13).
func (s *Server) deleteItem(w http.ResponseWriter, r *http.Request, areas bool) {
	ctx := r.Context()
	id := r.PathValue("id")
	ua, ul, err := s.usage(ctx)
	if err != nil {
		s.internal(w, err)
		return
	}
	used := ul[id]
	if areas {
		used = ua[id]
	}
	if len(used) > 0 {
		names := make([]string, len(used))
		for i, u := range used {
			names[i] = u.Name
		}
		writeJSON(w, http.StatusConflict, map[string]any{
			"error":   "still used by: " + strings.Join(names, ", "),
			"used_by": used,
		})
		return
	}
	if areas {
		err = s.Store.DeleteArea(ctx, id)
	} else {
		err = s.Store.DeleteList(ctx, id)
	}
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "not found")
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) deleteArea(w http.ResponseWriter, r *http.Request) { s.deleteItem(w, r, true) }
func (s *Server) deleteList(w http.ResponseWriter, r *http.Request) { s.deleteItem(w, r, false) }
