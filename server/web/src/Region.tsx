// Region drawing (circle or polygon on the map), shared by the rule editor and the
// library's area editor. The map itself (RegionMap, MapLibre) is loaded on demand.
import { useEffect, useState } from "preact/hooks";
import type { ComponentType } from "preact";
import type { RegionMapProps } from "./RegionMap";
import { api, type AircraftView, type Region, type Status } from "./api";
import { circleRing, haversineKm } from "./geo";

export const DEFAULT_RADIUS_KM = 25;

let regionMapModule: Promise<ComponentType<RegionMapProps>> | null = null;
const loadRegionMap = () => (regionMapModule ??= import("./RegionMap").then((m) => m.default));

function centroid(pts: [number, number][]): [number, number] {
  const n = pts.length || 1;
  return [pts.reduce((s, p) => s + p[0], 0) / n, pts.reduce((s, p) => s + p[1], 0) / n];
}

export function defaultCircle(status: Status | null): Region {
  const h = status?.home;
  return { type: "circle", center: h ? [h.lat, h.lon] : [59, 15], radius_km: DEFAULT_RADIUS_KM };
}

interface MapViewProps {
  region: Region;
  onChange?: (r: Region) => void; // omitted: read-only
  status: Status | null;
  matching?: Set<string>;
  focus: number;
}

/** The map with live aircraft, editable when onChange is given. */
export function MapView({ region, onChange, status, matching, focus }: MapViewProps) {
  const [Map, setMap] = useState<ComponentType<RegionMapProps> | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [aircraft, setAircraft] = useState<AircraftView[]>([]);

  useEffect(() => {
    loadRegionMap()
      .then((c) => setMap(() => c))
      .catch((e) => setLoadError(String(e)));
    const load = () => api.aircraft().then(setAircraft).catch(() => {});
    load();
    const t = setInterval(load, 3000);
    return () => clearInterval(t);
  }, []);

  if (loadError) return <div class="test-error">Could not load the map: {loadError}</div>;
  if (!Map || !status) return <div class="region-map loading">Loading map…</div>;
  return (
    <Map
      region={region}
      onChange={onChange ?? (() => {})}
      readOnly={!onChange}
      home={status.home}
      styleDark={status.map_style_dark}
      styleLight={status.map_style_light}
      aircraft={aircraft}
      matching={matching ?? new Set()}
      focus={focus}
    />
  );
}

interface DrawerProps {
  region: Region;
  onChange: (r: Region) => void;
  status: Status | null;
  matching?: Set<string>;
  focus: number;
  setFocus: (f: (n: number) => number) => void;
  extra?: preact.ComponentChildren; // more buttons in the toolbar
}

/** Shape toolbar plus the editable map. */
export function RegionDrawer({ region, onChange, status, matching, focus, setFocus, extra }: DrawerProps) {
  const home = status?.home;
  const homePt: [number, number] | undefined = home ? [home.lat, home.lon] : undefined;

  const setShape = (type: "circle" | "polygon") => {
    if (region.type === type) return;
    if (type === "polygon") {
      // Start from a hexagon on the current circle, ready to drag into shape.
      const c = region.center ?? homePt ?? [59, 15];
      onChange({ type: "polygon", points: circleRing(c, region.radius_km ?? DEFAULT_RADIUS_KM, 6) });
    } else {
      const pts = region.points ?? [];
      const c = pts.length ? centroid(pts) : homePt ?? [59, 15];
      const km = pts.length ? Math.max(...pts.map((p) => haversineKm(c, p))) : DEFAULT_RADIUS_KM;
      onChange({ type: "circle", center: c, radius_km: Math.round(km * 10) / 10 || DEFAULT_RADIUS_KM });
    }
  };
  const pts = region.points ?? [];

  return (
    <>
      <div class="region-head">
        <div class="seg">
          <button class={region.type === "circle" ? "active" : ""} onClick={() => setShape("circle")}>
            Circle
          </button>
          <button class={region.type === "polygon" ? "active" : ""} onClick={() => setShape("polygon")}>
            Polygon
          </button>
        </div>
        {region.type === "circle" && (
          <label class="radius">
            Radius
            <input
              type="number"
              min={0.5}
              step={0.5}
              value={region.radius_km ?? DEFAULT_RADIUS_KM}
              onInput={(e) => {
                const v = Number(e.currentTarget.value);
                if (v > 0) onChange({ ...region, radius_km: v });
              }}
            />
            km
          </label>
        )}
        {region.type === "circle" && homePt && (
          <button
            class="btn small"
            onClick={() => {
              onChange({ ...region, center: homePt });
              setFocus((f) => f + 1);
            }}
          >
            Center on home
          </button>
        )}
        {region.type === "polygon" && (
          <>
            <span class="muted small">{pts.length} points</span>
            <button class="btn small" disabled={!pts.length} onClick={() => onChange({ ...region, points: pts.slice(0, -1) })}>
              Undo point
            </button>
            <button class="btn small" disabled={!pts.length} onClick={() => onChange({ ...region, points: [] })}>
              Clear
            </button>
          </>
        )}
        <button class="btn small ghost" onClick={() => setFocus((f) => f + 1)}>
          Fit view
        </button>
        {extra}
      </div>
      <p class="muted small region-help">
        {region.type === "circle"
          ? "Drag the middle to move the circle and the edge handle to resize it."
          : "Click the map to add a point; it goes into the nearest edge. Drag a point to move it, double-click it to remove it."}{" "}
        {matching && (
          <>
            <span class="legend-hit">●</span> matches the whole rule right now.
          </>
        )}
      </p>
      <MapView region={region} onChange={onChange} status={status} matching={matching} focus={focus} />
    </>
  );
}

export function describeRegion(r: Region): string {
  if (r.type === "circle") return `Circle, ${r.radius_km} km`;
  return `Polygon, ${r.points?.length ?? 0} points`;
}
