import { useContext, useEffect, useMemo, useRef, useState } from "preact/hooks";
import { MapView, RegionDrawer, defaultCircle, describeRegion } from "./Region";
import { LIST_CMPS, LibraryContext } from "./library";
import {
  api,
  isGroup,
  type AircraftView,
  type Condition,
  type FieldInfo,
  type Group,
  type Node,
  type Region,
  type Rule,
  type Status,
} from "./api";
import { AircraftTable } from "./AircraftTable";
import { normPriority, PRIORITIES } from "./format";

// Must match rules.MaxDepth on the Go side (the root group counts as level 1).
const MAX_DEPTH = 4;

const CMP_OPTIONS: Record<string, string> = {
  eq: "is one of",
  glob: "matches wildcard",
  contains: "contains",
  regex: "matches regex",
  between: "is between",
  exists: "is present",
  lt: "is below",
  lte: "is at most",
  gt: "is above",
  gte: "is at least",
  is: "is",
};

const KIND_LABEL = { string: "Text", number: "Number", bool: "Yes / no" } as const;

function defaultCondition(f: FieldInfo): Condition {
  switch (f.kind) {
    case "number":
      return { field: f.name, cmp: "lt", value: 0 };
    case "bool":
      return { field: f.name, cmp: "is", value: true };
    default:
      return { field: f.name, cmp: "eq", value: [] };
  }
}

function defaultValue(f: FieldInfo, cmp: string): Condition["value"] {
  if (cmp === "exists" || cmp === "is") return true;
  if (cmp === "between") return f.kind === "number" ? [0, 0] : ["", ""];
  if (f.kind === "number") return 0;
  if (cmp === "regex") return "";
  return [];
}

export function emptyRule(): Omit<Rule, "id"> & { id?: string } {
  return {
    name: "",
    enabled: true,
    match: { op: "all", items: [{ field: "reg", cmp: "eq", value: [] }] },
    notify: { priority: 3, mode: "sighting" },
  };
}

interface EditorProps {
  initial: Omit<Rule, "id"> & { id?: string };
  fields: FieldInfo[];
  linkBase: string;
  status: Status | null;
  onLibraryChanged: () => void;
  onSaved: () => void;
  onCancel: () => void;
}

export function RuleEditor({ initial, fields, linkBase, status, onLibraryChanged, onSaved, onCancel }: EditorProps) {
  const [rule, setRule] = useState(() => ({ ...initial, match: normalize(initial.match) as Group }));
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [test, setTest] = useState<{ matches: AircraftView[]; checked: number } | null>(null);
  const [testError, setTestError] = useState<string | null>(null);
  const testSeq = useRef(0);

  // Re-test against current traffic whenever the rule changes (debounced), and every
  // few seconds while the editor is open so the list follows traffic.
  const ruleKey = JSON.stringify({ region: rule.region, area: rule.area, match: rule.match, notify: rule.notify });
  const matching = useMemo(() => new Set((test?.matches ?? []).map((a) => a.hex)), [test]);
  useEffect(() => {
    const run = () => {
      const seq = ++testSeq.current;
      api
        .testRule({ ...rule, name: rule.name || "test" })
        .then((r) => {
          if (seq !== testSeq.current) return;
          setTest(r);
          setTestError(null);
        })
        .catch((e) => {
          if (seq !== testSeq.current) return;
          setTest(null);
          setTestError(cleanError(e.message));
        });
    };
    const first = setTimeout(run, 350);
    const every = setInterval(run, 5000);
    return () => {
      clearTimeout(first);
      clearInterval(every);
    };
  }, [ruleKey]);

  const save = async () => {
    setSaving(true);
    setSaveError(null);
    try {
      if (rule.id) await api.updateRule(rule as Rule);
      else await api.createRule(rule);
      onSaved();
    } catch (e: any) {
      setSaveError(cleanError(e.message));
    } finally {
      setSaving(false);
    }
  };

  const n = rule.notify;
  const setNotify = (patch: Partial<Rule["notify"]>) => setRule({ ...rule, notify: { ...n, ...patch } });
  const mode = n.mode ?? "sighting";

  return (
    <div class="page editor">
      <div class="editor-head">
        <h2>{rule.id ? "Edit rule" : "New rule"}</h2>
        <label class="switch">
          <input
            type="checkbox"
            checked={rule.enabled !== false}
            onChange={(e) => setRule({ ...rule, enabled: e.currentTarget.checked })}
          />
          <span>Enabled</span>
        </label>
      </div>

      <label class="field-block">
        <span>Name</span>
        <input
          type="text"
          value={rule.name}
          placeholder="e.g. Military heavies"
          onInput={(e) => setRule({ ...rule, name: e.currentTarget.value })}
        />
        <small>Shown as the notification title, followed by the registration or callsign.</small>
      </label>

      <h3>Region</h3>
      <RegionSection
        region={rule.region}
        area={rule.area}
        status={status}
        matching={matching}
        onChange={(region, area) => setRule({ ...rule, region, area })}
        onLibraryChanged={onLibraryChanged}
      />

      <h3>Match</h3>
      <GroupEditor
        group={rule.match}
        depth={1}
        fields={fields}
        onChange={(g) => setRule({ ...rule, match: g })}
      />

      <h3>Notification</h3>
      <div class="card notify-grid">
        <label class="field-block">
          <span>Priority</span>
          <select value={normPriority(n.priority)} onChange={(e) => setNotify({ priority: Number(e.currentTarget.value) })}>
            {[4, 3, 2].map((p) => (
              <option value={p}>{PRIORITIES[p]}</option>
            ))}
          </select>
          <small>
            Low is silent, High vibrates longer. The notification is kept up to date while the aircraft is in range. When
            it is gone or stops matching, Default and High notifications are marked so; Low ones are removed.
          </small>
        </label>

        <label class="field-block">
          <span>When to notify</span>
          <select value={mode} onChange={(e) => setNotify({ mode: e.currentTarget.value as any })}>
            <option value="sighting">Once per sighting</option>
            <option value="transition">Every time it starts matching</option>
          </select>
          <small>
            {mode === "sighting"
              ? "One notification per aircraft. It can notify again after the aircraft has stopped matching for the re-arm time."
              : "For squawks and emergencies: notifies each time the condition becomes true, at most once per cooldown."}
          </small>
        </label>

        {mode === "sighting" ? (
          <label class="field-block">
            <span>Re-arm after (minutes)</span>
            <input
              type="number"
              min={1}
              value={n.rearm_minutes || 30}
              onInput={(e) => setNotify({ rearm_minutes: Math.max(1, Number(e.currentTarget.value) || 30) })}
            />
          </label>
        ) : (
          <label class="field-block">
            <span>Cooldown (seconds)</span>
            <input
              type="number"
              min={1}
              value={n.cooldown_seconds || 60}
              onInput={(e) => setNotify({ cooldown_seconds: Math.max(1, Number(e.currentTarget.value) || 60) })}
            />
          </label>
        )}

        <label class="field-block">
          <span>Tags</span>
          <ListInput
            value={n.tags ?? []}
            placeholder="e.g. airplane, warning"
            onChange={(tags) => setNotify({ tags: tags.length ? tags : undefined })}
          />
          <small>
            ntfy tags; emoji short codes like <code>airplane</code> or <code>rotating_light</code> show as icons.
          </small>
        </label>

        <label class="field-block">
          <span>Topic</span>
          <input
            type="text"
            value={n.topic ?? ""}
            placeholder="default"
            onInput={(e) => setNotify({ topic: e.currentTarget.value.trim() || undefined })}
          />
          <small>Leave empty for the default topic. The ntfy token must be allowed to write to any other topic.</small>
        </label>
      </div>

      <div class="editor-actions">
        <button class="btn primary" onClick={save} disabled={saving}>
          {saving ? "Saving…" : "Save rule"}
        </button>
        <button class="btn" onClick={onCancel}>
          Cancel
        </button>
        {saveError && <span class="inline-error">{saveError}</span>}
      </div>

      <h3>Matches right now</h3>
      {testError ? (
        <div class="test-error">{testError}</div>
      ) : test ? (
        <>
          <p class="muted">
            {test.matches.length} of {test.checked} aircraft in view match. Updates every few seconds.
          </p>
          {test.matches.length > 0 && <AircraftTable aircraft={test.matches} linkBase={linkBase} />}
        </>
      ) : (
        <p class="muted">Checking…</p>
      )}
    </div>
  );
}

// The server prefixes errors with the rule id and the path in the tree; the path is
// useful, the throwaway id is not.
function cleanError(msg: string): string {
  return msg.replace(/^rule "[^"]*": /, "");
}

interface GroupProps {
  group: Group;
  depth: number;
  fields: FieldInfo[];
  onChange: (g: Group) => void;
  onRemove?: () => void;
}

function GroupEditor({ group, depth, fields, onChange, onRemove }: GroupProps) {
  const setItem = (i: number, n: Node) => onChange({ ...group, items: group.items.map((x, j) => (j === i ? n : x)) });
  const removeItem = (i: number) => onChange({ ...group, items: group.items.filter((_, j) => j !== i) });
  const add = (n: Node) => onChange({ ...group, items: [...group.items, n] });
  const firstField = fields.find((f) => f.name === "reg") ?? fields[0];

  return (
    <div class={`group depth-${depth}${group.not ? " negated" : ""}`}>
      <div class="group-head">
        <div class="seg">
          <button class={group.op === "all" ? "active" : ""} onClick={() => onChange({ ...group, op: "all" })}>
            All of
          </button>
          <button class={group.op === "any" ? "active" : ""} onClick={() => onChange({ ...group, op: "any" })}>
            Any of
          </button>
        </div>
        <label class="not-toggle" title="Match when this group does NOT match">
          <input type="checkbox" checked={!!group.not} onChange={(e) => onChange({ ...group, not: e.currentTarget.checked })} />
          NOT
        </label>
        <span class="group-hint">{group.op === "all" ? "every line must match" : "at least one line must match"}</span>
        {onRemove && (
          <button class="icon-btn" title="Remove group" onClick={onRemove}>
            ✕
          </button>
        )}
      </div>
      <div class="group-items">
        {group.items.length === 0 && <div class="muted small">Empty group: add a condition.</div>}
        {group.items.map((item, i) =>
          isGroup(item) ? (
            <GroupEditor
              key={i}
              group={item}
              depth={depth + 1}
              fields={fields}
              onChange={(g) => setItem(i, g)}
              onRemove={() => removeItem(i)}
            />
          ) : (
            <ConditionRow
              key={i}
              cond={item}
              fields={fields}
              onChange={(c) => setItem(i, c)}
              onRemove={() => removeItem(i)}
            />
          ),
        )}
      </div>
      <div class="group-actions">
        <button class="btn small" onClick={() => firstField && add(defaultCondition(firstField))}>
          + Condition
        </button>
        <button
          class="btn small"
          disabled={depth >= MAX_DEPTH}
          title={depth >= MAX_DEPTH ? `Groups can nest at most ${MAX_DEPTH} levels` : "Add a nested group"}
          onClick={() =>
            firstField && add({ op: group.op === "all" ? "any" : "all", items: [defaultCondition(firstField)] })
          }
        >
          + Group
        </button>
      </div>
    </div>
  );
}

interface CondProps {
  cond: Condition;
  fields: FieldInfo[];
  onChange: (c: Condition) => void;
  onRemove: () => void;
}

function ConditionRow({ cond, fields, onChange, onRemove }: CondProps) {
  const f = fields.find((x) => x.name === cond.field);
  const byKind = useMemo(() => {
    const m: Record<string, FieldInfo[]> = { string: [], number: [], bool: [] };
    for (const x of fields) m[x.kind].push(x);
    return m;
  }, [fields]);

  const setField = (name: string) => {
    const nf = fields.find((x) => x.name === name)!;
    if (f && nf.kind === f.kind && nf.cmps.includes(cond.cmp)) onChange({ ...cond, field: name });
    else onChange({ ...defaultCondition(nf), not: cond.not });
  };
  const setCmp = (cmp: string) =>
    cond.list && LIST_CMPS.includes(cmp)
      ? onChange({ ...cond, cmp })
      : onChange({ ...cond, cmp, list: undefined, value: f ? defaultValue(f, cmp) : undefined });
  const lib = useContext(LibraryContext);
  const canUseList = f?.kind === "string" && LIST_CMPS.includes(cond.cmp === "in" ? "eq" : cond.cmp);
  const savedList = cond.list ? lib.lists.find((l) => l.id === cond.list) : undefined;

  return (
    <div class={`cond${cond.not ? " negated" : ""}`}>
      <select class="cond-field" value={cond.field} onChange={(e) => setField(e.currentTarget.value)} title={f?.desc}>
        {!f && <option value={cond.field}>{cond.field} (unknown)</option>}
        {(["string", "number", "bool"] as const).map((k) => (
          <optgroup label={KIND_LABEL[k]}>
            {byKind[k].map((x) => (
              <option value={x.name}>{fieldLabel(x)}</option>
            ))}
          </optgroup>
        ))}
      </select>
      {f && f.kind !== "bool" && (
        <select class="cond-cmp" value={cond.cmp} onChange={(e) => setCmp(e.currentTarget.value)}>
          {f.cmps.map((c) => (
            <option value={c}>{CMP_OPTIONS[c] ?? c}</option>
          ))}
        </select>
      )}
      {canUseList && (lib.lists.length > 0 || cond.list) && (
        <select
          class="cond-source"
          title="Type the values here, or use a saved list from the Library"
          value={cond.list ?? ""}
          onChange={(e) => {
            const id = e.currentTarget.value;
            if (id) onChange({ ...cond, list: id, value: undefined });
            else onChange({ ...cond, list: undefined, value: f ? defaultValue(f, cond.cmp) : undefined });
          }}
        >
          <option value="">typed values</option>
          <optgroup label="Saved lists">
            {lib.lists.map((l) => (
              <option value={l.id}>{l.name}</option>
            ))}
            {cond.list && !savedList && <option value={cond.list}>{cond.list} (missing)</option>}
          </optgroup>
        </select>
      )}
      {f && cond.list ? (
        <a class="cond-value list-chip" href={`/library/lists/${encodeURIComponent(cond.list)}`} target="_blank" rel="noopener" title="Open the list in a new tab">
          {savedList ? `${savedList.values.length} values: ${savedList.values.slice(0, 6).join(", ")}${savedList.values.length > 6 ? ", …" : ""}` : "missing list"}
        </a>
      ) : (
        f && <ValueEditor key={cond.field + "/" + cond.cmp} field={f} cond={cond} onChange={(value) => onChange({ ...cond, value })} />
      )}
      <label class="not-toggle" title="Invert this condition">
        <input type="checkbox" checked={!!cond.not} onChange={(e) => onChange({ ...cond, not: e.currentTarget.checked })} />
        NOT
      </label>
      <button class="icon-btn" title="Remove condition" onClick={onRemove}>
        ✕
      </button>
    </div>
  );
}

const SHORT_LABELS: Record<string, string> = {
  hex: "ICAO hex",
  reg: "Registration",
  type: "Type code",
  desc: "Type description",
  callsign: "Callsign",
  operator: "Operator code",
  origin: "Origin airport",
  destination: "Destination airport",
  origin_country: "Origin country",
  destination_country: "Destination country",
  route: "Route",
  route_plausible: "Route plausible",
  squawk: "Squawk",
  category: "Category",
  source: "Data source",
  emergency: "Emergency status",
  alt: "Altitude (ft)",
  gs: "Ground speed (kt)",
  distance_km: "Distance (km)",
  distance_nm: "Distance (nm)",
  on_ground: "On the ground",
  military: "Military",
  interesting: "Interesting",
  pia: "PIA address",
  ladd: "LADD",
  emergency_active: "Emergency active",
};

const fieldLabel = (f: FieldInfo) => SHORT_LABELS[f.name] ?? f.desc;

const PLACEHOLDERS: Record<string, string> = {
  hex: "4ab123, 4ab1*",
  reg: "SE-ABC, SE-L*",
  type: "A400, C130",
  callsign: "SVF*, POLIS*",
  squawk: "7500, 7600, 7700",
  category: "A7",
  desc: "hercules",
};

function ValueEditor({ field, cond, onChange }: { field: FieldInfo; cond: Condition; onChange: (v: Condition["value"]) => void }) {
  const v = cond.value;
  if (cond.cmp === "is" || cond.cmp === "exists") {
    const yes = cond.cmp === "is" ? "yes" : "present";
    const no = cond.cmp === "is" ? "no" : "missing";
    return (
      <select class="cond-value" value={v === false ? "false" : "true"} onChange={(e) => onChange(e.currentTarget.value === "true")}>
        <option value="true">{yes}</option>
        <option value="false">{no}</option>
      </select>
    );
  }
  if (cond.cmp === "between") {
    const pair = Array.isArray(v) && v.length === 2 ? v : ["", ""];
    const num = field.kind === "number";
    const set = (i: number, s: string) => {
      const next = [...pair] as any[];
      next[i] = num ? Number(s) : s.trim();
      onChange(next as any);
    };
    return (
      <span class="cond-value between">
        {num ? (
          <input type="number" value={String(pair[0])} onInput={(e) => set(0, e.currentTarget.value)} />
        ) : (
          <input type="text" value={String(pair[0])} onInput={(e) => set(0, e.currentTarget.value)} />
        )}
        <span>and</span>
        {num ? (
          <input type="number" value={String(pair[1])} onInput={(e) => set(1, e.currentTarget.value)} />
        ) : (
          <input type="text" value={String(pair[1])} onInput={(e) => set(1, e.currentTarget.value)} />
        )}
      </span>
    );
  }
  if (field.kind === "number") {
    return (
      <input
        class="cond-value"
        type="number"
        value={typeof v === "number" ? v : 0}
        onInput={(e) => onChange(Number(e.currentTarget.value))}
      />
    );
  }
  if (cond.cmp === "regex") {
    return (
      <input
        class="cond-value mono"
        type="text"
        value={typeof v === "string" ? v : Array.isArray(v) ? v.join("|") : ""}
        placeholder="^SVF\d+$"
        onInput={(e) => onChange(e.currentTarget.value)}
      />
    );
  }
  const list = Array.isArray(v) ? (v as string[]) : typeof v === "string" && v ? [v] : [];
  return (
    <ListInput
      class="cond-value"
      value={list}
      placeholder={PLACEHOLDERS[field.name] ?? "comma separated"}
      onChange={onChange}
    />
  );
}

// A comma-separated list in a text box. Keeps the raw text locally so typing "A400, "
// doesn't lose the trailing comma between keystrokes; also accepts newlines, so a pasted
// column of registrations works.
function ListInput({ value, onChange, placeholder, class: cls }: { value: string[]; onChange: (v: string[]) => void; placeholder?: string; class?: string }) {
  const [text, setText] = useState(value.join(", "));
  // Follow outside changes (e.g. a sibling condition removed, so this row now shows
  // another condition), but not our own edits, which parse back to the same list.
  useEffect(() => {
    if (parseList(text).join("\n") !== value.join("\n")) setText(value.join(", "));
  }, [value.join("\n")]);
  return (
    <input
      class={cls}
      type="text"
      value={text}
      placeholder={placeholder}
      onInput={(e) => {
        const t = e.currentTarget.value;
        setText(t);
        onChange(parseList(t));
      }}
      onPaste={(e) => {
        const pasted = e.clipboardData?.getData("text") ?? "";
        if (pasted.includes("\n")) {
          e.preventDefault();
          const items = [...value, ...parseList(pasted)];
          setText(items.join(", "));
          onChange(items);
        }
      }}
    />
  );
}

const parseList = (t: string) =>
  t
    .split(/[,\n\r\t]/)
    .map((s) => s.trim())
    .filter(Boolean);

// "in" is an alias of "eq" on the server (rules files may use either); the editor only
// offers "eq", so show and save it as that.
function normalize(n: Node): Node {
  if (isGroup(n)) return { ...n, items: n.items.map(normalize) };
  return n.cmp === "in" ? { ...n, cmp: "eq" } : n;
}


// ---- region ----

interface RegionSectionProps {
  region?: Region;
  area?: string;
  status: Status | null;
  matching: Set<string>;
  onChange: (region: Region | undefined, area: string | undefined) => void;
  onLibraryChanged: () => void;
}

function RegionSection({ region, area, status, matching, onChange, onLibraryChanged }: RegionSectionProps) {
  const lib = useContext(LibraryContext);
  const [focus, setFocus] = useState(0);
  const [saveName, setSaveName] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const mode = area ? "saved" : region ? "draw" : "any";
  const saved = area ? lib.areas.find((a) => a.id === area) : undefined;

  const saveToLibrary = async () => {
    if (!region || !saveName?.trim()) return;
    setSaveError(null);
    try {
      const a = await api.createArea({ name: saveName.trim(), region });
      onLibraryChanged();
      onChange(undefined, a.id);
      setSaveName(null);
    } catch (e: any) {
      setSaveError(e.message);
    }
  };

  return (
    <div class="card region">
      <div class="region-head">
        <div class="seg">
          <button class={mode === "any" ? "active" : ""} onClick={() => onChange(undefined, undefined)}>
            Anywhere
          </button>
          <button
            class={mode === "saved" ? "active" : ""}
            disabled={lib.areas.length === 0}
            title={lib.areas.length === 0 ? "No saved areas yet: draw one and save it to the library" : ""}
            onClick={() => {
              if (mode !== "saved" && lib.areas.length) {
                onChange(undefined, lib.areas[0].id);
                setFocus((f) => f + 1);
              }
            }}
          >
            Saved area
          </button>
          <button
            class={mode === "draw" ? "active" : ""}
            onClick={() => {
              if (mode === "draw") return;
              // From a saved area, start from a copy of it.
              onChange(saved ? structuredClone(saved.region) : defaultCircle(status), undefined);
              setFocus((f) => f + 1);
            }}
          >
            Draw on map
          </button>
        </div>
        {mode === "saved" && (
          <>
            <select
              value={area}
              onChange={(e) => {
                onChange(undefined, e.currentTarget.value);
                setFocus((f) => f + 1);
              }}
            >
              {lib.areas.map((a) => (
                <option value={a.id}>{a.name}</option>
              ))}
              {!saved && <option value={area}>{area} (missing)</option>}
            </select>
            {saved && <span class="muted small">{describeRegion(saved.region)}</span>}
            {saved && (
              <a class="btn small" href={`/library/areas/${encodeURIComponent(saved.id)}`} target="_blank" rel="noopener">
                Edit area ↗
              </a>
            )}
          </>
        )}
      </div>

      {mode === "any" && <p class="muted small">The rule matches wherever the aircraft is, also when its position is unknown.</p>}

      {mode === "saved" && saved && (
        <>
          <p class="muted small region-help">
            Linked to the library: changing the area there changes this rule too. Aircraft without a known position never
            match. <span class="legend-hit">●</span> matches the whole rule right now.
          </p>
          <MapView region={saved.region} status={status} matching={matching} focus={focus} />
        </>
      )}

      {mode === "draw" && region && (
        <>
          <RegionDrawer
            region={region}
            onChange={(r) => onChange(r, undefined)}
            status={status}
            matching={matching}
            focus={focus}
            setFocus={setFocus}
            extra={
              saveName === null ? (
                <button class="btn small" onClick={() => setSaveName("")} title="Save this area to the library and link the rule to it">
                  Save to library…
                </button>
              ) : (
                <span class="save-area">
                  <input
                    type="text"
                    placeholder="Area name, e.g. Linköping"
                    value={saveName}
                    autoFocus
                    onInput={(e) => setSaveName(e.currentTarget.value)}
                    onKeyDown={(e) => e.key === "Enter" && saveToLibrary()}
                  />
                  <button class="btn small primary" disabled={!saveName.trim()} onClick={saveToLibrary}>
                    Save
                  </button>
                  <button class="btn small ghost" onClick={() => setSaveName(null)}>
                    Cancel
                  </button>
                </span>
              )
            }
          />
          {saveError && <div class="inline-error">{saveError}</div>}
          <p class="muted small">Aircraft without a known position never match a rule with an area.</p>
        </>
      )}
    </div>
  );
}
