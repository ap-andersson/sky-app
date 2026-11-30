import { useCallback, useEffect, useState } from "preact/hooks";
import {
  api,
  type AircraftView,
  type Alert,
  type FieldInfo,
  type Library,
  type Region,
  type Rule,
  type Status,
  type StoredRule,
} from "./api";
import { LibraryContext, listNames } from "./library";
import { RegionDrawer, defaultCircle, describeRegion } from "./Region";
import { AircraftTable } from "./AircraftTable";
import { RuleEditor, emptyRule } from "./RuleEditor";
import { describe, fmtAgo, fmtTime, normPriority, PRIORITIES, ruleLink, tar1090Link } from "./format";
import { applyTheme, loadSettings, saveSettings, type Theme } from "./settings";

// ---- routing: plain paths with the History API ----

type Route =
  | { page: "rules" }
  | { page: "edit"; id: string | null; prefill?: { hex?: string; reg?: string; type?: string } }
  | { page: "alerts"; rule?: string }
  | { page: "live" }
  | { page: "library" }
  | { page: "area"; id: string | null }
  | { page: "list"; id: string | null }
  | { page: "settings" };

function parseRoute(): Route {
  const path = location.pathname.replace(/\/+$/, "");
  const q = new URLSearchParams(location.search);
  if (path === "/rules/new") {
    return { page: "edit", id: null, prefill: { hex: q.get("hex") ?? undefined, reg: q.get("reg") ?? undefined, type: q.get("type") ?? undefined } };
  }
  const m = path.match(/^\/rules\/(.+)$/);
  if (m) return { page: "edit", id: decodeURIComponent(m[1]) };
  if (path === "/alerts") return { page: "alerts", rule: q.get("rule") ?? undefined };
  if (path === "/live") return { page: "live" };
  if (path === "/library") return { page: "library" };
  const lib = path.match(/^\/library\/(areas|lists)\/(.+)$/);
  if (lib) {
    const id = lib[2] === "new" ? null : decodeURIComponent(lib[2]);
    return lib[1] === "areas" ? { page: "area", id } : { page: "list", id };
  }
  if (path === "/settings") return { page: "settings" };
  return { page: "rules" };
}

function navigate(to: string) {
  history.pushState(null, "", to);
  window.dispatchEvent(new PopStateEvent("popstate"));
  window.scrollTo(0, 0);
}

function useRoute(): Route {
  const [route, setRoute] = useState(parseRoute);
  useEffect(() => {
    const on = () => setRoute(parseRoute());
    window.addEventListener("popstate", on);
    return () => window.removeEventListener("popstate", on);
  }, []);
  return route;
}

// Intercepts plain left clicks on in-app links so they don't reload the page.
function Link({ href, class: cls, children }: { href: string; class?: string; children: any }) {
  return (
    <a
      href={href}
      class={cls}
      onClick={(e) => {
        if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
        e.preventDefault();
        navigate(href);
      }}
    >
      {children}
    </a>
  );
}

function usePoll<T>(fn: () => Promise<T>, ms: number, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(() => {
    fn()
      .then((d) => {
        setData(d);
        setError(null);
      })
      .catch((e) => setError(e.message));
  }, deps);
  useEffect(() => {
    load();
    if (!ms) return;
    const t = setInterval(load, ms);
    return () => clearInterval(t);
  }, [load, ms]);
  return { data, error, reload: load };
}

// ---- app shell ----

export function App() {
  const route = useRoute();
  const status = usePoll(api.status, 5000);
  const [fields, setFields] = useState<FieldInfo[]>([]);
  useEffect(() => {
    api.fields().then(setFields).catch(() => {});
  }, []);

  const active = route.page === "edit" ? "rules" : route.page === "area" || route.page === "list" ? "library" : route.page;
  const nav = [
    { key: "rules", label: "Rules", href: "/rules" },
    { key: "alerts", label: "Alerts", href: "/alerts" },
    { key: "live", label: "Live", href: "/live" },
    { key: "library", label: "Library", href: "/library" },
    { key: "settings", label: "Settings", href: "/settings" },
  ];

  return (
    <>
      <header class="header">
        <Link href="/rules" class="header-left">
          <img class="brand-mark" src="/favicon.svg" alt="" width={36} height={36} />
          <h1>SkyAlert</h1>
        </Link>
        <StatusPill status={status.data} error={status.error} />
      </header>
      <nav class="main-nav" aria-label="Main">
        <div class="main-nav-items">
          {nav.map((n) => (
            <Link href={n.href} class={active === n.key ? "nav-btn active" : "nav-btn"}>
              {n.label}
            </Link>
          ))}
        </div>
      </nav>
      {status.data?.dry_run && (
        <div class="banner warn">Dry run is on: matches are logged and recorded, but nothing is sent to ntfy.</div>
      )}
      <main>
        {route.page === "rules" && <RulesPage />}
        {route.page === "edit" && (
          <EditPage id={route.id} prefill={route.prefill} fields={fields} status={status.data} />
        )}
        {route.page === "alerts" && <AlertsPage rule={route.rule} linkBase={status.data?.link_base ?? ""} />}
        {route.page === "live" && <LivePage linkBase={status.data?.link_base ?? ""} />}
        {route.page === "library" && <LibraryPage />}
        {route.page === "area" && <AreaEditPage id={route.id} status={status.data} />}
        {route.page === "list" && <ListEditPage id={route.id} />}
        {route.page === "settings" && <SettingsPage status={status.data} reloadStatus={status.reload} />}
      </main>
    </>
  );
}

function StatusPill({ status, error }: { status: Status | null; error: string | null }) {
  if (error) return <span class="pill bad" title={error}>Offline</span>;
  if (!status) return <span class="pill">…</span>;
  const stale = !status.last_poll || Date.now() - new Date(status.last_poll).getTime() > 15000;
  if (stale || status.source_error)
    return (
      <span class="pill bad" title={status.source_error ?? "No data from the feed"}>
        Feed down
      </span>
    );
  return (
    <span class="pill ok" title={`Last poll ${fmtTime(status.last_poll)}`}>
      <span class="dot" /> {status.aircraft} aircraft · {status.rules_enabled} rules
    </span>
  );
}

// ---- rules ----

function RulesPage() {
  const rules = usePoll(api.rules, 15000);
  const library = usePoll(api.library, 30000);
  const names = listNames(library.data);
  const areaName = (id: string) => library.data?.areas.find((a) => a.id === id)?.name ?? id;
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const toggle = async (r: StoredRule) => {
    setBusy(r.id);
    try {
      await api.updateRule({ ...r, enabled: !(r.enabled !== false) });
      rules.reload();
    } catch (e: any) {
      setError(e.message);
    } finally {
      setBusy(null);
    }
  };
  const remove = async (r: StoredRule) => {
    if (!window.confirm(`Delete the rule "${r.name}"? Its alert history is kept.`)) return;
    setBusy(r.id);
    try {
      await api.deleteRule(r.id);
      rules.reload();
    } catch (e: any) {
      setError(e.message);
    } finally {
      setBusy(null);
    }
  };

  return (
    <div class="page">
      <div class="page-head">
        <h2>Rules</h2>
        <Link href="/rules/new" class="btn primary">
          + New rule
        </Link>
      </div>
      {(error || rules.error) && <div class="error">{error ?? rules.error}</div>}
      {!rules.data ? (
        <div class="loading">Loading…</div>
      ) : rules.data.length === 0 ? (
        <div class="empty">
          No rules yet. <Link href="/rules/new">Create the first one</Link>.
        </div>
      ) : (
        <div class="rule-list">
          {rules.data.map((r) => {
            const on = r.enabled !== false;
            return (
              <div class={on ? "card rule-card" : "card rule-card off"} key={r.id}>
                <div class="rule-main">
                  <div class="rule-title">
                    <Link href={ruleLink(r)}>{r.name}</Link>
                    <span class={`badge prio-${normPriority(r.notify.priority)}`}>{PRIORITIES[normPriority(r.notify.priority)]}</span>
                    {r.notify.mode === "transition" && <span class="badge">on change</span>}
                    {!on && <span class="badge">disabled</span>}
                  </div>
                  <div class="rule-desc mono">
                    {r.area && <span class="region-tag">In {areaName(r.area)}</span>}
                    {r.region && <span class="region-tag">{describeRegion(r.region)}</span>}
                    {describe(r.match, names)}
                  </div>
                  <div class="rule-meta muted">
                    {r.stats.count > 0 ? (
                      <Link href={`/alerts?rule=${encodeURIComponent(r.id)}`}>
                        {r.stats.count} alert{r.stats.count === 1 ? "" : "s"}, last {fmtAgo(r.stats.last)}
                      </Link>
                    ) : (
                      "No alerts yet"
                    )}
                  </div>
                </div>
                <div class="rule-actions">
                  <label class="switch" title={on ? "Disable" : "Enable"}>
                    <input type="checkbox" checked={on} disabled={busy === r.id} onChange={() => toggle(r)} />
                    <span class="sr-only">Enabled</span>
                  </label>
                  <Link href={ruleLink(r)} class="btn small">
                    Edit
                  </Link>
                  <button class="btn small danger" disabled={busy === r.id} onClick={() => remove(r)}>
                    Delete
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}

function EditPage({
  id,
  prefill,
  fields,
  status,
}: {
  id: string | null;
  prefill?: { hex?: string; reg?: string; type?: string };
  fields: FieldInfo[];
  status: Status | null;
}) {
  const [initial, setInitial] = useState<(Omit<Rule, "id"> & { id?: string }) | null>(null);
  const [error, setError] = useState<string | null>(null);
  const library = usePoll(api.library, 0);

  useEffect(() => {
    if (!id) {
      const r = emptyRule();
      if (prefill?.reg) {
        r.name = prefill.reg;
        r.match = { op: "all", items: [{ field: "reg", cmp: "eq", value: [prefill.reg] }] };
      } else if (prefill?.hex) {
        r.name = prefill.hex.toUpperCase();
        r.match = { op: "all", items: [{ field: "hex", cmp: "eq", value: [prefill.hex] }] };
      }
      setInitial(r);
      return;
    }
    api
      .rules()
      .then((rs) => {
        const r = rs.find((x) => x.id === id);
        if (!r) setError("No such rule.");
        else setInitial({ id: r.id, name: r.name, enabled: r.enabled, region: r.region, area: r.area, match: r.match, notify: r.notify });
      })
      .catch((e) => setError(e.message));
  }, [id]);

  if (error) return <div class="error">{error}</div>;
  if (!initial || fields.length === 0 || !library.data) return <div class="loading">Loading…</div>;
  return (
    <LibraryContext.Provider value={library.data}>
      <RuleEditor
        key={id ?? "new"}
        initial={initial}
        fields={fields}
        linkBase={status?.link_base ?? ""}
        status={status}
        onLibraryChanged={library.reload}
        onSaved={() => navigate("/rules")}
        onCancel={() => (history.length > 1 ? history.back() : navigate("/rules"))}
      />
    </LibraryContext.Provider>
  );
}

// ---- alerts ----

const PAGE = 50;

function AlertsPage({ rule, linkBase }: { rule?: string; linkBase: string }) {
  const [alerts, setAlerts] = useState<Alert[] | null>(null);
  const [more, setMore] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadFirst = useCallback(() => {
    api
      .alerts({ rule, limit: PAGE })
      .then((a) => {
        // Keep pages already loaded below the newest ones.
        setAlerts((prev) => {
          if (!prev || prev.length <= PAGE) {
            setMore(a.length === PAGE);
            return a;
          }
          const ids = new Set(a.map((x) => x.id));
          return [...a, ...prev.filter((x) => !ids.has(x.id) && x.id < a[a.length - 1].id)];
        });
        setError(null);
      })
      .catch((e) => setError(e.message));
  }, [rule]);

  useEffect(() => {
    setAlerts(null);
    loadFirst();
    const t = setInterval(loadFirst, 10000);
    return () => clearInterval(t);
  }, [loadFirst]);

  const loadMore = () => {
    if (!alerts?.length) return;
    api
      .alerts({ rule, before: alerts[alerts.length - 1].id, limit: PAGE })
      .then((a) => {
        setAlerts([...alerts, ...a]);
        setMore(a.length === PAGE);
      })
      .catch((e) => setError(e.message));
  };

  return (
    <div class="page">
      <div class="page-head">
        <h2>Alerts</h2>
        {rule && (
          <span class="filter-tag">
            Rule: {alerts?.[0]?.rule_name ?? rule}{" "}
            <Link href="/alerts" class="clear">
              ✕
            </Link>
          </span>
        )}
      </div>
      {error && <div class="error">{error}</div>}
      {!alerts ? (
        <div class="loading">Loading…</div>
      ) : alerts.length === 0 ? (
        <div class="empty">No alerts yet.</div>
      ) : (
        <>
          <div class="alert-list">
            {alerts.map((a) => {
              const link = tar1090Link(linkBase, a.hex);
              return (
                <div class="card alert-card" key={a.id}>
                  <div class="alert-head">
                    <span class="alert-time mono">{fmtTime(a.at)}</span>
                    <Link href={`/alerts?rule=${encodeURIComponent(a.rule_id)}`} class="badge rule">
                      {a.rule_name}
                    </Link>
                    <Delivery d={a.delivery} />
                  </div>
                  <div class="alert-title">
                    {link ? (
                      <a href={link} target="_blank" rel="noopener">
                        {a.title}
                      </a>
                    ) : (
                      a.title
                    )}
                  </div>
                  <pre class="alert-msg">{a.message}</pre>
                </div>
              );
            })}
          </div>
          {more && (
            <div class="pagination">
              <button class="btn" onClick={loadMore}>
                Load older
              </button>
            </div>
          )}
        </>
      )}
    </div>
  );
}

function Delivery({ d }: { d: string }) {
  if (d === "sent") return <span class="badge ok">sent</span>;
  if (d === "summarised") return <span class="badge" title="Rate limited: sent as part of a summary">in summary</span>;
  if (d === "dry-run") return <span class="badge">dry run</span>;
  if (d === "queued") return <span class="badge">queued</span>;
  return (
    <span class="badge bad" title={d}>
      failed
    </span>
  );
}

// ---- live ----

function LivePage({ linkBase }: { linkBase: string }) {
  const ac = usePoll(api.aircraft, 2000);
  const rules = usePoll(api.rules, 30000);
  const [filter, setFilter] = useState("");
  const [onlyHits, setOnlyHits] = useState(false);

  const names: Record<string, string> = {};
  for (const r of rules.data ?? []) names[r.id] = r.name;

  const f = filter.trim().toLowerCase();
  const list = (ac.data ?? []).filter((a: AircraftView) => {
    if (onlyHits && a.matches.length === 0) return false;
    if (!f) return true;
    return [a.hex, a.reg, a.callsign, a.type, a.desc, a.squawk].some((x) => x?.toLowerCase().includes(f));
  });
  const hits = (ac.data ?? []).filter((a) => a.matches.length > 0).length;

  return (
    <div class="page">
      <div class="page-head">
        <h2>Live</h2>
        <span class="muted">
          {ac.data ? `${ac.data.length} aircraft, ${hits} matching a rule` : ""}
        </span>
      </div>
      <p class="page-intro">
        What the feed sees right now, closest first, with the rules each aircraft matches. Matching here
        doesn't mean a notification was sent: each rule notifies once per sighting.
      </p>
      <div class="toolbar">
        <input
          type="search"
          placeholder="Filter: reg, callsign, type, hex, squawk"
          value={filter}
          onInput={(e) => setFilter(e.currentTarget.value)}
        />
        <label class="check">
          <input type="checkbox" checked={onlyHits} onChange={(e) => setOnlyHits(e.currentTarget.checked)} /> Only matching
        </label>
      </div>
      {ac.error && <div class="error">{ac.error}</div>}
      {!ac.data ? (
        <div class="loading">Loading…</div>
      ) : list.length === 0 ? (
        <div class="empty">Nothing to show.</div>
      ) : (
        <AircraftTable
          aircraft={list}
          linkBase={linkBase}
          ruleNames={names}
          onCreateRule={(a) => {
            const p = new URLSearchParams();
            if (a.reg) p.set("reg", a.reg);
            else p.set("hex", a.hex);
            navigate("/rules/new?" + p);
          }}
        />
      )}
    </div>
  );
}

// ---- settings ----

function SettingsPage({ status, reloadStatus }: { status: Status | null; reloadStatus: () => void }) {
  const [settings, setSettings] = useState(loadSettings);
  const [testMsg, setTestMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [importMsg, setImportMsg] = useState<{ ok: boolean; text: string } | null>(null);

  const setTheme = (theme: Theme) => {
    const s = { ...settings, theme };
    setSettings(s);
    saveSettings(s);
    applyTheme(theme);
  };

  const sendTest = async () => {
    setTestMsg(null);
    try {
      await api.testNotify();
      setTestMsg({ ok: true, text: "Sent. Check your phone." });
    } catch (e: any) {
      setTestMsg({ ok: false, text: e.message });
    }
    reloadStatus();
  };

  const importFile = async (file: File) => {
    setImportMsg(null);
    try {
      const data = JSON.parse(await file.text());
      const r = await api.importBackup(data);
      setImportMsg({
        ok: true,
        text: `Imported ${r.rules} rules, ${r.areas} areas and ${r.lists} lists. Items with an id that already existed were replaced.`,
      });
    } catch (e: any) {
      setImportMsg({ ok: false, text: e.message });
    }
  };

  return (
    <div class="page">
      <h2>Settings</h2>

      <fieldset class="setting">
        <legend>Notifications</legend>
        {status ? (
          <dl class="kv">
            <dt>ntfy server</dt>
            <dd class="mono">{status.ntfy_url || "not set"}</dd>
            <dt>Default topic</dt>
            <dd class="mono">{status.topic}</dd>
            <dt>Rate limit</dt>
            <dd>{status.max_per_minute ? `${status.max_per_minute} per minute, the rest summarised` : "none"}</dd>
            <dt>Last sent</dt>
            <dd>{fmtAgo(status.last_sent)}</dd>
            <dt>Kept up to date</dt>
            <dd>{status.live_notifications} notifications on the phone</dd>
            {status.pending > 0 && (
              <>
                <dt>Held back</dt>
                <dd>{status.pending} (will be sent as a summary)</dd>
              </>
            )}
            {status.send_error && (
              <>
                <dt>Last error</dt>
                <dd class="danger">{status.send_error}</dd>
              </>
            )}
          </dl>
        ) : (
          <div class="muted">Loading…</div>
        )}
        <div class="row">
          <button class="btn" onClick={sendTest} disabled={status?.dry_run}>
            Send test notification
          </button>
          {testMsg && <span class={testMsg.ok ? "ok-text" : "inline-error"}>{testMsg.text}</span>}
        </div>
      </fieldset>

      <fieldset class="setting">
        <legend>Feed</legend>
        {status && (
          <dl class="kv">
            <dt>Source</dt>
            <dd class="mono">{status.source_url}</dd>
            <dt>Last poll</dt>
            <dd>{fmtTime(status.last_poll)}</dd>
            {status.source_error && (
              <>
                <dt>Error</dt>
                <dd class="danger">{status.source_error}</dd>
              </>
            )}
            <dt>Route lookups</dt>
            <dd>
              {status.route_api ? (
                <>
                  <span class="mono">{status.route_api}</span>
                  {status.routes && (
                    <div class="muted small">
                      {status.routes.known} routes known of {status.routes.cached} callsigns cached ·{" "}
                      {status.routes.requests} requests · last answer {fmtAgo(status.routes.last_ok)}
                    </div>
                  )}
                  {status.routes?.last_error && <div class="danger small">{status.routes.last_error}</div>}
                </>
              ) : (
                "off"
              )}
            </dd>
            <dt>Distance measured from</dt>
            <dd>{status.home_set ? "Home position (SKYALERT_HOME_LAT/LON)" : "The receiver"}</dd>
            <dt>Running since</dt>
            <dd>{fmtTime(status.started)}</dd>
          </dl>
        )}
        <p class="setting-help">These come from environment variables and are changed in the container config.</p>
      </fieldset>

      <fieldset class="setting">
        <legend>Backup</legend>
        <p class="setting-help">
          Export all rules and the library (areas and lists) as one JSON file, or import a file exported earlier.
          Importing adds everything in it, replacing items with the same id.
        </p>
        <div class="row">
          <a class="btn" href="/api/export" download>
            Export
          </a>
          <label class="btn">
            Import…
            <input
              type="file"
              accept="application/json,.json"
              hidden
              onChange={(e) => {
                const f = e.currentTarget.files?.[0];
                if (f) importFile(f);
                e.currentTarget.value = "";
              }}
            />
          </label>
          {importMsg && <span class={importMsg.ok ? "ok-text" : "inline-error"}>{importMsg.text}</span>}
        </div>
      </fieldset>

      <fieldset class="setting">
        <legend>Theme</legend>
        <div class="setting-options">
          {(["dark", "light", "auto"] as Theme[]).map((t) => (
            <label class="setting-option">
              <input type="radio" name="theme" checked={settings.theme === t} onChange={() => setTheme(t)} />
              {t === "auto" ? "Follow system" : t[0].toUpperCase() + t.slice(1)}
            </label>
          ))}
        </div>
      </fieldset>
    </div>
  );
}

// ---- library ----

function UsedBy({ refs }: { refs: { id: string; name: string }[] }) {
  if (!refs.length) return <span class="muted small">Not used by any rule</span>;
  return (
    <span class="muted small">
      Used by{" "}
      {refs.map((r, i) => (
        <>
          {i > 0 && ", "}
          <Link href={ruleLink(r)}>{r.name}</Link>
        </>
      ))}
    </span>
  );
}

function LibraryPage() {
  const lib = usePoll(api.library, 0);
  const [error, setError] = useState<string | null>(null);

  const remove = async (kind: "area" | "list", id: string, name: string) => {
    if (!window.confirm(`Delete the ${kind} "${name}"?`)) return;
    setError(null);
    try {
      if (kind === "area") await api.deleteArea(id);
      else await api.deleteList(id);
      lib.reload();
    } catch (e: any) {
      setError(`Can't delete "${name}": ${e.message}. Change those rules first.`);
    }
  };

  return (
    <div class="page">
      <h2>Library</h2>
      <p class="page-intro">
        Areas and lists you can reuse in rules. Rules link to them, so changing one here changes every rule that uses
        it. Something a rule still uses can't be deleted.
      </p>
      {(error || lib.error) && <div class="error">{error ?? lib.error}</div>}

      <div class="page-head lib-head">
        <h3>Areas</h3>
        <Link href="/library/areas/new" class="btn small primary">
          + New area
        </Link>
      </div>
      {!lib.data ? (
        <div class="loading">Loading…</div>
      ) : lib.data.areas.length === 0 ? (
        <div class="empty small">No saved areas. Make one here, or draw one in a rule and use "Save to library…".</div>
      ) : (
        lib.data.areas.map((a) => (
          <div class="card lib-card" key={a.id}>
            <div class="lib-main">
              <div class="rule-title">
                <Link href={`/library/areas/${encodeURIComponent(a.id)}`}>{a.name}</Link>
                <span class="badge">{describeRegion(a.region)}</span>
              </div>
              <UsedBy refs={a.used_by} />
            </div>
            <div class="rule-actions">
              <Link href={`/library/areas/${encodeURIComponent(a.id)}`} class="btn small">
                Edit
              </Link>
              <button
                class="btn small danger"
                disabled={a.used_by.length > 0}
                title={a.used_by.length ? "Used by rules: change them first" : ""}
                onClick={() => remove("area", a.id, a.name)}
              >
                Delete
              </button>
            </div>
          </div>
        ))
      )}

      <div class="page-head lib-head">
        <h3>Lists</h3>
        <Link href="/library/lists/new" class="btn small primary">
          + New list
        </Link>
      </div>
      {!lib.data ? null : lib.data.lists.length === 0 ? (
        <div class="empty small">No saved lists yet, e.g. military type codes or callsign patterns.</div>
      ) : (
        lib.data.lists.map((l) => (
          <div class="card lib-card" key={l.id}>
            <div class="lib-main">
              <div class="rule-title">
                <Link href={`/library/lists/${encodeURIComponent(l.id)}`}>{l.name}</Link>
                <span class="badge">{l.values.length} values</span>
              </div>
              {l.description && <div class="lib-desc">{l.description}</div>}
              <div class="rule-desc mono">
                {l.values.slice(0, 12).join(", ")}
                {l.values.length > 12 ? ", …" : ""}
              </div>
              <UsedBy refs={l.used_by} />
            </div>
            <div class="rule-actions">
              <Link href={`/library/lists/${encodeURIComponent(l.id)}`} class="btn small">
                Edit
              </Link>
              <button
                class="btn small danger"
                disabled={l.used_by.length > 0}
                title={l.used_by.length ? "Used by rules: change them first" : ""}
                onClick={() => remove("list", l.id, l.name)}
              >
                Delete
              </button>
            </div>
          </div>
        ))
      )}
    </div>
  );
}

function useLibraryItem<T extends { id: string }>(id: string | null, pick: (l: Library) => T[]) {
  const [item, setItem] = useState<T | null | undefined>(undefined); // undefined: loading, null: new
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (!id) {
      setItem(null);
      return;
    }
    api
      .library()
      .then((l) => {
        const it = pick(l).find((x) => x.id === id);
        if (it) setItem(it);
        else setError("Not found.");
      })
      .catch((e) => setError(e.message));
  }, [id]);
  return { item, error };
}

function AreaEditPage({ id, status }: { id: string | null; status: Status | null }) {
  const { item, error } = useLibraryItem(id, (l) => l.areas);
  const [name, setName] = useState("");
  const [region, setRegion] = useState<Region | null>(null);
  const [focus, setFocus] = useState(0);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (item === undefined || (item === null && !status)) return;
    setName(item?.name ?? "");
    setRegion(item ? item.region : defaultCircle(status));
    setFocus((f) => f + 1);
  }, [item, !!status]);

  const save = async () => {
    if (!region) return;
    setSaving(true);
    setSaveError(null);
    try {
      if (id) await api.updateArea(id, { name, region });
      else await api.createArea({ name, region });
      navigate("/library");
    } catch (e: any) {
      setSaveError(e.message);
    } finally {
      setSaving(false);
    }
  };

  if (error) return <div class="error">{error}</div>;
  if (!region) return <div class="loading">Loading…</div>;
  return (
    <div class="page editor">
      <h2>{id ? "Edit area" : "New area"}</h2>
      <label class="field-block">
        <span>Name</span>
        <input type="text" value={name} placeholder="e.g. Linköping" onInput={(e) => setName(e.currentTarget.value)} />
      </label>
      {item && item.used_by.length > 0 && (
        <p class="banner info">
          Changes apply to {item.used_by.length} rule{item.used_by.length === 1 ? "" : "s"}: {item.used_by.map((r) => r.name).join(", ")}.
        </p>
      )}
      <div class="card region">
        <RegionDrawer region={region} onChange={setRegion} status={status} focus={focus} setFocus={setFocus} />
      </div>
      <div class="editor-actions">
        <button class="btn primary" onClick={save} disabled={saving || !name.trim()}>
          {saving ? "Saving…" : "Save area"}
        </button>
        <button class="btn" onClick={() => navigate("/library")}>
          Cancel
        </button>
        {saveError && <span class="inline-error">{saveError}</span>}
      </div>
    </div>
  );
}

function ListEditPage({ id }: { id: string | null }) {
  const { item, error } = useLibraryItem(id, (l) => l.lists);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [text, setText] = useState("");
  const [saveError, setSaveError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (item === undefined) return;
    setName(item?.name ?? "");
    setDescription(item?.description ?? "");
    setText((item?.values ?? []).join("\n"));
  }, [item]);

  // One value per line; commas also separate, so a pasted "A400, C130" works.
  const values = text
    .split(/[\n,]/)
    .map((v) => v.trim())
    .filter(Boolean);

  const save = async () => {
    setSaving(true);
    setSaveError(null);
    try {
      const body = { name, description, values };
      if (id) await api.updateList(id, body);
      else await api.createList(body);
      navigate("/library");
    } catch (e: any) {
      setSaveError(e.message);
    } finally {
      setSaving(false);
    }
  };

  if (error) return <div class="error">{error}</div>;
  if (item === undefined) return <div class="loading">Loading…</div>;
  return (
    <div class="page editor">
      <h2>{id ? "Edit list" : "New list"}</h2>
      <label class="field-block">
        <span>Name</span>
        <input type="text" value={name} placeholder="e.g. Military transports" onInput={(e) => setName(e.currentTarget.value)} />
      </label>
      <label class="field-block">
        <span>Description</span>
        <input type="text" value={description} placeholder="optional" onInput={(e) => setDescription(e.currentTarget.value)} />
      </label>
      {item && item.used_by.length > 0 && (
        <p class="banner info">
          Changes apply to {item.used_by.length} rule{item.used_by.length === 1 ? "" : "s"}: {item.used_by.map((r) => r.name).join(", ")}.
        </p>
      )}
      <label class="field-block">
        <span>Values, one per line ({values.length})</span>
        <textarea class="mono list-values" value={text} rows={14} onInput={(e) => setText(e.currentTarget.value)} />
        <small>
          How the values are used depends on the rule's comparison: <b>is one of</b> takes them as exact values (e.g.{" "}
          <code>C130</code>), <b>matches wildcard</b> as patterns with <code>*</code> and <code>?</code> (e.g.{" "}
          <code>SVF*</code>), <b>contains</b> as text to look for, and <b>matches regex</b> as regular expressions (e.g.{" "}
          <code>^SVF\d+$</code>); any one value matching is enough. Case doesn't matter. Duplicates and empty lines are
          dropped when saving.
        </small>
      </label>
      <div class="editor-actions">
        <button class="btn primary" onClick={save} disabled={saving || !name.trim() || values.length === 0}>
          {saving ? "Saving…" : "Save list"}
        </button>
        <button class="btn" onClick={() => navigate("/library")}>
          Cancel
        </button>
        {saveError && <span class="inline-error">{saveError}</span>}
      </div>
    </div>
  );
}
