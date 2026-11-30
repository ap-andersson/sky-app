import { isGroup, type Condition, type Node, type Rule } from "./api";

export function fmtTime(iso?: string): string {
  if (!iso) return "never";
  const d = new Date(iso);
  const today = new Date();
  const sameDay = d.toDateString() === today.toDateString();
  const time = d.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  return sameDay ? time : `${d.toLocaleDateString()} ${time}`;
}

export function fmtAgo(iso?: string): string {
  if (!iso) return "never";
  const s = Math.max(0, (Date.now() - new Date(iso).getTime()) / 1000);
  if (s < 5) return "just now";
  if (s < 60) return `${Math.round(s)} s ago`;
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  return `${Math.round(s / 86400)} d ago`;
}

const COMPASS = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"];
export const compass = (deg: number) => COMPASS[Math.round(deg / 45) % 8];

// The three priorities, as ntfy priorities. Older rules may still say 1 or 5.
export const PRIORITIES: Record<number, string> = {
  2: "Low",
  3: "Default",
  4: "High",
};

export const normPriority = (p?: number) => (!p || p === 3 ? 3 : p < 3 ? 2 : 4);

const CMP_TEXT: Record<string, string> = {
  eq: "is",
  in: "is",
  glob: "matches",
  contains: "contains",
  regex: "matches regex",
  between: "between",
  exists: "is present",
  lt: "<",
  lte: "≤",
  gt: ">",
  gte: "≥",
  is: "is",
};

export const cmpLabel = (cmp: string) => CMP_TEXT[cmp] ?? cmp;

function describeCondition(c: Condition, listNames: Record<string, string>): string {
  const v = c.value;
  let s: string;
  if (c.list) s = `${c.field} ${cmpLabel(c.cmp)} [${listNames[c.list] ?? c.list}]`;
  else if (c.cmp === "is") s = v === false ? `not ${c.field}` : c.field;
  else if (c.cmp === "exists") s = v === false ? `no ${c.field}` : `has ${c.field}`;
  else if (c.cmp === "between" && Array.isArray(v)) s = `${c.field} ${v[0]}–${v[1]}`;
  else s = `${c.field} ${cmpLabel(c.cmp)} ${Array.isArray(v) ? v.join(", ") : String(v)}`;
  return c.not ? `NOT (${s})` : s;
}

/** One-line, human-readable summary of a match tree. */
export function describe(n: Node, listNames: Record<string, string> = {}, top = true): string {
  if (!isGroup(n)) return describeCondition(n, listNames);
  const parts = n.items.map((i) => describe(i, listNames, false));
  let s = parts.join(n.op === "all" ? " AND " : " OR ");
  if (!top && parts.length > 1) s = `(${s})`;
  return n.not ? `NOT ${top ? `(${s})` : s}` : s;
}

export const ruleLink = (r: Pick<Rule, "id">) => `/rules/${encodeURIComponent(r.id)}`;

export function tar1090Link(base: string, hex: string): string | null {
  if (!base) return null;
  return base.replace(/\/+$/, "") + "/?icao=" + encodeURIComponent(hex);
}

