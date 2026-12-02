package store

import (
	"context"
	"encoding/json"
	"fmt"
	"time"

	"github.com/ap-andersson/sky-alert/internal/rules"
)

// Area is a saved region.
type Area struct {
	ID        string       `json:"id"`
	Name      string       `json:"name"`
	Region    rules.Region `json:"region"`
	CreatedAt time.Time    `json:"created_at"`
	UpdatedAt time.Time    `json:"updated_at"`
}

// List is a saved list of values, one per line in the UI.
type List struct {
	ID          string    `json:"id"`
	Name        string    `json:"name"`
	Description string    `json:"description"`
	Values      []string  `json:"values"`
	CreatedAt   time.Time `json:"created_at"`
	UpdatedAt   time.Time `json:"updated_at"`
}

// Areas returns all saved areas by name.
func (s *Store) Areas(ctx context.Context) ([]Area, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, region, created_at, updated_at FROM areas ORDER BY name COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Area{}
	for rows.Next() {
		var a Area
		var region string
		var c, u int64
		if err := rows.Scan(&a.ID, &a.Name, &region, &c, &u); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(region), &a.Region); err != nil {
			return nil, fmt.Errorf("area %s: %w", a.ID, err)
		}
		a.CreatedAt, a.UpdatedAt = time.UnixMilli(c), time.UnixMilli(u)
		out = append(out, a)
	}
	return out, rows.Err()
}

// SaveArea inserts or replaces a saved area.
func (s *Store) SaveArea(ctx context.Context, a Area) error {
	region, err := json.Marshal(a.Region)
	if err != nil {
		return err
	}
	now := time.Now().UnixMilli()
	_, err = s.db.ExecContext(ctx, `INSERT INTO areas (id, name, region, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
		ON CONFLICT(id) DO UPDATE SET name = excluded.name, region = excluded.region, updated_at = excluded.updated_at`,
		a.ID, a.Name, string(region), now, now)
	return err
}

// DeleteArea removes a saved area. Callers check first that no rule uses it.
func (s *Store) DeleteArea(ctx context.Context, id string) error {
	return s.deleteRow(ctx, "areas", id)
}

// Lists returns all saved lists by name.
func (s *Store) Lists(ctx context.Context) ([]List, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, description, vals, created_at, updated_at FROM lists ORDER BY name COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []List{}
	for rows.Next() {
		var l List
		var vals string
		var c, u int64
		if err := rows.Scan(&l.ID, &l.Name, &l.Description, &vals, &c, &u); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(vals), &l.Values); err != nil {
			return nil, fmt.Errorf("list %s: %w", l.ID, err)
		}
		l.CreatedAt, l.UpdatedAt = time.UnixMilli(c), time.UnixMilli(u)
		out = append(out, l)
	}
	return out, rows.Err()
}

// SaveList inserts or replaces a saved list.
func (s *Store) SaveList(ctx context.Context, l List) error {
	if l.Values == nil {
		l.Values = []string{}
	}
	vals, err := json.Marshal(l.Values)
	if err != nil {
		return err
	}
	now := time.Now().UnixMilli()
	_, err = s.db.ExecContext(ctx, `INSERT INTO lists (id, name, description, vals, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)
		ON CONFLICT(id) DO UPDATE SET name = excluded.name, description = excluded.description, vals = excluded.vals,
			updated_at = excluded.updated_at`,
		l.ID, l.Name, l.Description, string(vals), now, now)
	return err
}

// DeleteList removes a saved list. Callers check first that no rule uses it.
func (s *Store) DeleteList(ctx context.Context, id string) error {
	return s.deleteRow(ctx, "lists", id)
}

func (s *Store) deleteRow(ctx context.Context, table, id string) error {
	res, err := s.db.ExecContext(ctx, `DELETE FROM `+table+` WHERE id = ?`, id) // table is a constant
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// Library loads the saved areas and lists in the form the rule compiler uses.
func (s *Store) Library(ctx context.Context) (*rules.Library, error) {
	areas, err := s.Areas(ctx)
	if err != nil {
		return nil, err
	}
	lists, err := s.Lists(ctx)
	if err != nil {
		return nil, err
	}
	lib := &rules.Library{Areas: map[string]rules.Region{}, Lists: map[string][]string{}}
	for _, a := range areas {
		lib.Areas[a.ID] = a.Region
	}
	for _, l := range lists {
		lib.Lists[l.ID] = l.Values
	}
	return lib, nil
}
