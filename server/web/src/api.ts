// Types and calls for sky-alert's /api. Mirrors internal/api, internal/rules,
// internal/store and internal/monitor on the Go side.

export type Cmp = string;
export type Value = string | string[] | number | [number, number] | boolean;

export interface Group {
  op: "all" | "any";
  not?: boolean;
  items: Node[];
}

export interface Condition {
  field: string;
  cmp: Cmp;
  value?: Value;
  list?: string; // id of a saved list, instead of value
  not?: boolean;
}

export type Node = Group | Condition;

export const isGroup = (n: Node): n is Group => "op" in n && !!(n as Group).op;

export interface Notify {
  topic?: string;
  priority?: number;
  tags?: string[];
  mode?: "sighting" | "transition";
  rearm_minutes?: number;
  cooldown_seconds?: number;
}

export interface Region {
  type: "circle" | "polygon";
  center?: [number, number]; // [lat, lon]
  radius_km?: number;
  points?: [number, number][];
}

export interface Rule {
  id: string;
  name: string;
  enabled?: boolean;
  region?: Region; // drawn area
  area?: string; // id of a saved area, instead of region
  match: Group;
  notify: Notify;
}

export interface StoredRule extends Rule {
  created_at: string;
  updated_at: string;
  stats: { count: number; last?: string };
}

export interface FieldInfo {
  name: string;
  kind: "string" | "number" | "bool";
  desc: string;
  cmps: string[];
}

export interface AircraftView {
  hex: string;
  reg?: string;
  callsign?: string;
  type?: string;
  desc?: string;
  alt?: number;
  on_ground?: boolean;
  gs?: number;
  track?: number;
  lat?: number;
  lon?: number;
  squawk?: string;
  emergency?: string;
  category?: string;
  source?: string;
  military?: boolean;
  distance_km?: number;
  bearing?: number;
  route?: FlightRoute;
  seen: number;
  matches: string[];
}

export interface Alert {
  id: number;
  at: string;
  rule_id: string;
  rule_name: string;
  hex: string;
  reg: string;
  callsign: string;
  type: string;
  title: string;
  message: string;
  delivery: string;
}

export interface Status {
  source_url: string;
  last_poll?: string;
  source_error?: string;
  aircraft: number;
  rules_enabled: number;
  ntfy_url: string;
  topic: string;
  last_sent?: string;
  send_error?: string;
  pending: number;
  dry_run: boolean;
  home_set: boolean;
  link_base: string;
  max_per_minute: number;
  started: string;
  home?: { lat: number; lon: number };
  map_style_dark: string;
  map_style_light: string;
  live_notifications: number;
  route_api?: string;
  routes?: { cached: number; known: number; requests: number; errors: number; last_error?: string; last_ok?: string };
}

export interface Airport {
  icao: string;
  iata?: string;
  name?: string;
  location?: string;
  country?: string;
}

export interface FlightRoute {
  airports: Airport[];
  plausible: boolean;
}

export interface RuleRef {
  id: string;
  name: string;
}

export interface SavedArea {
  id: string;
  name: string;
  region: Region;
  used_by: RuleRef[];
}

export interface SavedList {
  id: string;
  name: string;
  description: string;
  values: string[];
  used_by: RuleRef[];
}

export interface Library {
  areas: SavedArea[];
  lists: SavedList[];
}

export class ApiError extends Error {}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const init: RequestInit = { method, headers: {} };
  if (body !== undefined) {
    init.body = JSON.stringify(body);
    (init.headers as Record<string, string>)["Content-Type"] = "application/json";
  }
  const res = await fetch("/api" + path, init);
  if (res.status === 204) return undefined as T;
  let data: any = null;
  try {
    data = await res.json();
  } catch {
    // non-JSON error page
  }
  if (!res.ok) throw new ApiError(data?.error ?? `${res.status} ${res.statusText}`);
  return data as T;
}

export const api = {
  status: () => call<Status>("GET", "/status"),
  fields: () => call<FieldInfo[]>("GET", "/fields"),
  rules: () => call<StoredRule[]>("GET", "/rules"),
  createRule: (r: Omit<Rule, "id">) => call<Rule>("POST", "/rules", r),
  updateRule: (r: Rule) => call<Rule>("PUT", "/rules/" + encodeURIComponent(r.id), stripRule(r)),
  deleteRule: (id: string) => call<void>("DELETE", "/rules/" + encodeURIComponent(id)),
  testRule: (r: Omit<Rule, "id">) =>
    call<{ matches: AircraftView[]; checked: number }>("POST", "/rules/test", stripRule(r)),
  alerts: (opts: { rule?: string; before?: number; limit?: number } = {}) => {
    const p = new URLSearchParams();
    if (opts.rule) p.set("rule", opts.rule);
    if (opts.before) p.set("before", String(opts.before));
    if (opts.limit) p.set("limit", String(opts.limit));
    return call<Alert[]>("GET", "/alerts?" + p);
  },
  aircraft: () => call<AircraftView[]>("GET", "/aircraft"),
  testNotify: () => call<{ sent: boolean }>("POST", "/test-notify", {}),
  importBackup: (data: unknown) => call<{ rules: number; areas: number; lists: number }>("POST", "/import", data),
  library: () => call<Library>("GET", "/library"),
  createArea: (a: { name: string; region: Region }) => call<SavedArea>("POST", "/areas", a),
  updateArea: (id: string, a: { name: string; region: Region }) => call<SavedArea>("PUT", "/areas/" + encodeURIComponent(id), a),
  deleteArea: (id: string) => call<void>("DELETE", "/areas/" + encodeURIComponent(id)),
  createList: (l: { name: string; description: string; values: string[] }) => call<SavedList>("POST", "/lists", l),
  updateList: (id: string, l: { name: string; description: string; values: string[] }) =>
    call<SavedList>("PUT", "/lists/" + encodeURIComponent(id), l),
  deleteList: (id: string) => call<void>("DELETE", "/lists/" + encodeURIComponent(id)),
};

// The API rejects unknown fields, so send only what a rule is made of.
function stripRule(r: Partial<Rule>): Partial<Rule> {
  const out: Partial<Rule> = { name: r.name, enabled: r.enabled, region: r.region, area: r.area, match: r.match, notify: r.notify };
  if (r.id) out.id = r.id;
  return out;
}
