// The region map: MapLibre GL with OpenFreeMap styles, and a small editor for one circle
// or one polygon. Loaded on demand (see RuleEditor), so MapLibre is only downloaded when
// a rule uses a map region.
import { useEffect, useRef } from "preact/hooks";
import {
  LngLatBounds,
  Map as MlMap,
  Marker,
  NavigationControl,
  setWorkerUrl,
  type GeoJSONSource,
  type MapMouseEvent,
} from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
// The worker has no imports of its own, so it can be served as a plain asset.
import workerUrl from "maplibre-gl/dist/maplibre-gl-worker.mjs?url";
import type { AircraftView, Region } from "./api";
import { circleRing, destination, haversineKm } from "./geo";

setWorkerUrl(workerUrl);

export interface RegionMapProps {
  region: Region;
  onChange: (r: Region) => void;
  home?: { lat: number; lon: number };
  styleDark: string;
  styleLight: string;
  aircraft: AircraftView[];
  matching: Set<string>; // hex of aircraft the whole rule matches now
  focus: number; // bump to re-fit the view to the region (or home)
  readOnly?: boolean; // show the region without handles
}

const isLight = () => document.documentElement.dataset.theme === "light";

type Pt = [number, number]; // [lat, lon]
const ll = (p: Pt): [number, number] => [p[1], p[0]]; // to MapLibre's [lon, lat]

function handle(kind: "center" | "edge" | "vertex"): HTMLElement {
  const el = document.createElement("div");
  el.className = `map-handle ${kind}`;
  return el;
}

export default function RegionMap(props: RegionMapProps) {
  const box = useRef<HTMLDivElement>(null);
  const map = useRef<MlMap | null>(null);
  const markers = useRef<Marker[]>([]);
  const dragging = useRef<Marker | null>(null); // the handle being dragged
  // Listeners are attached once; they read the latest props through this ref.
  const latest = useRef(props);
  latest.current = props;

  // ---- create the map once ----
  useEffect(() => {
    const m = new MlMap({
      container: box.current!,
      style: isLight() ? props.styleLight : props.styleDark,
      center: props.home ? [props.home.lon, props.home.lat] : [15, 59],
      zoom: props.home ? 8 : 5,
      attributionControl: { compact: true },
      doubleClickZoom: false, // double clicks are used to remove polygon points
      dragRotate: false,
      pitchWithRotate: false,
    });
    m.touchZoomRotate.disableRotation();
    m.addControl(new NavigationControl({ showCompass: false }), "top-right");
    map.current = m;

    if (props.home) {
      const el = document.createElement("div");
      el.className = "map-home";
      el.title = "Home";
      new Marker({ element: el }).setLngLat([props.home.lon, props.home.lat]).addTo(m);
    }

    // Layers belong to the style, so they are added again after every style change.
    m.on("style.load", () => {
      m.addSource("region", { type: "geojson", data: emptyFC() });
      m.addLayer({ id: "region-fill", type: "fill", source: "region", paint: { "fill-color": "#4f8ff7", "fill-opacity": 0.14 } });
      m.addLayer({ id: "region-line", type: "line", source: "region", paint: { "line-color": "#4f8ff7", "line-width": 2 } });
      m.addSource("aircraft", { type: "geojson", data: emptyFC() });
      m.addLayer({
        id: "aircraft-dot",
        type: "circle",
        source: "aircraft",
        paint: {
          "circle-radius": ["case", ["get", "hit"], 6, 4],
          "circle-color": ["case", ["get", "hit"], "#f59e0b", isLight() ? "#5b6072" : "#8b8fa3"],
          "circle-stroke-width": 1.5,
          "circle-stroke-color": isLight() ? "#ffffff" : "#0f1117",
        },
      });
      m.addLayer({
        id: "aircraft-label",
        type: "symbol",
        source: "aircraft",
        layout: {
          "text-field": ["get", "label"],
          "text-font": ["Noto Sans Regular"],
          "text-size": 11,
          "text-offset": [0, 1.1],
          "text-anchor": "top",
          "text-optional": true,
        },
        paint: {
          "text-color": ["case", ["get", "hit"], "#f59e0b", isLight() ? "#161a22" : "#e4e6eb"],
          "text-halo-color": isLight() ? "#ffffff" : "#0f1117",
          "text-halo-width": 1.2,
        },
      });
      draw();
      drawAircraft();
    });

    m.on("click", (e: MapMouseEvent) => {
      const r = latest.current.region;
      if (r.type !== "polygon" || latest.current.readOnly) return;
      latest.current.onChange({ ...r, points: insertPoint(r.points ?? [], [e.lngLat.lat, e.lngLat.lng]) });
    });

    // Follow the app's theme.
    const obs = new MutationObserver(() => m.setStyle(isLight() ? latest.current.styleLight : latest.current.styleDark));
    obs.observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme"] });

    return () => {
      obs.disconnect();
      m.remove();
      map.current = null;
      markers.current = [];
    };
  }, []);

  // ---- draw the region and keep the handles in place ----
  function draw() {
    const m = map.current;
    if (!m) return;
    const r = latest.current.region;
    const src = m.getSource("region") as GeoJSONSource | undefined;

    let ring: Pt[] = [];
    let handles: { pos: Pt; kind: "center" | "edge" | "vertex"; idx: number }[] = [];
    if (r.type === "circle" && r.center) {
      ring = circleRing(r.center, r.radius_km ?? 1);
      handles = [
        { pos: r.center, kind: "center", idx: 0 },
        { pos: destination(r.center, 90, r.radius_km ?? 1), kind: "edge", idx: 1 },
      ];
    } else if (r.type === "polygon") {
      ring = r.points ?? [];
      handles = ring.map((p, i) => ({ pos: p, kind: "vertex" as const, idx: i }));
    }
    if (latest.current.readOnly) handles = [];

    if (src) {
      const coords = ring.map(ll);
      src.setData(
        ring.length >= 3
          ? { type: "Feature", properties: {}, geometry: { type: "Polygon", coordinates: [[...coords, coords[0]]] } }
          : ring.length === 2
            ? { type: "Feature", properties: {}, geometry: { type: "LineString", coordinates: coords } }
            : emptyFC(),
      );
    }

    // Rebuild handles when their number or kind changes; otherwise just move them (but
    // never the one being dragged, which MapLibre is already moving).
    const sameShape =
      markers.current.length === handles.length &&
      markers.current.every((mk, i) => mk.getElement().classList.contains(handles[i].kind));
    if (!sameShape) {
      markers.current.forEach((mk) => mk.remove());
      markers.current = handles.map((h) => makeHandle(h.kind, h.idx, h.pos));
    } else {
      markers.current.forEach((mk, i) => mk !== dragging.current && mk.setLngLat(ll(handles[i].pos)));
    }
  }

  function makeHandle(kind: "center" | "edge" | "vertex", idx: number, pos: Pt): Marker {
    const el = handle(kind);
    el.title =
      kind === "center" ? "Drag to move the circle" : kind === "edge" ? "Drag to change the radius" : "Drag to move, double-click to remove";
    const mk = new Marker({ element: el, draggable: true }).setLngLat(ll(pos)).addTo(map.current!);
    mk.on("dragstart", () => (dragging.current = mk));
    mk.on("dragend", () => {
      dragging.current = null;
      draw();
    });
    mk.on("drag", () => {
      const p = mk.getLngLat();
      const here: Pt = [p.lat, p.lng];
      const r = latest.current.region;
      if (kind === "center") latest.current.onChange({ ...r, center: here });
      else if (kind === "edge" && r.center)
        latest.current.onChange({ ...r, radius_km: Math.max(0.5, round1(haversineKm(r.center, here))) });
      else if (kind === "vertex") {
        const pts = [...(r.points ?? [])];
        pts[idx] = here;
        latest.current.onChange({ ...r, points: pts });
      }
    });
    if (kind === "vertex") {
      el.addEventListener("dblclick", (e) => {
        e.stopPropagation();
        const r = latest.current.region;
        latest.current.onChange({ ...r, points: (r.points ?? []).filter((_, i) => i !== idx) });
      });
      // A click on a handle must not also add a point on the map below it.
      el.addEventListener("click", (e) => e.stopPropagation());
    }
    return mk;
  }

  function drawAircraft() {
    const m = map.current;
    const src = m?.getSource("aircraft") as GeoJSONSource | undefined;
    if (!src) return;
    const { aircraft, matching } = latest.current;
    src.setData({
      type: "FeatureCollection",
      features: aircraft
        .filter((a) => a.lat != null && a.lon != null)
        .map((a) => ({
          type: "Feature" as const,
          properties: { label: a.reg || a.callsign || a.hex.toUpperCase(), hit: matching.has(a.hex) },
          geometry: { type: "Point" as const, coordinates: [a.lon!, a.lat!] },
        })),
    });
  }

  useEffect(draw, [JSON.stringify(props.region)]);
  useEffect(drawAircraft, [props.aircraft, props.matching]);

  // ---- fit the view to the region, or home ----
  useEffect(() => {
    const m = map.current;
    if (!m) return;
    const r = props.region;
    const pts: Pt[] =
      r.type === "circle" && r.center ? circleRing(r.center, r.radius_km ?? 1, 16) : r.type === "polygon" ? r.points ?? [] : [];
    if (pts.length >= 2) {
      const b = new LngLatBounds();
      pts.forEach((p) => b.extend(ll(p)));
      m.fitBounds(b, { padding: 40, maxZoom: 11, duration: 0 });
    } else if (props.home) {
      m.jumpTo({ center: [props.home.lon, props.home.lat], zoom: 8 });
    }
  }, [props.focus]);

  return <div ref={box} class="region-map" />;
}

const emptyFC = () => ({ type: "FeatureCollection" as const, features: [] });
const round1 = (n: number) => Math.round(n * 10) / 10;

// Inserts a clicked point into the edge it adds the least length to, so a point placed
// beside an edge bends that edge instead of always joining the last and first points
// (which would make the polygon cross itself).
function insertPoint(pts: Pt[], p: Pt): Pt[] {
  if (pts.length < 3) return [...pts, p];
  let best = 0;
  let bestCost = Infinity;
  for (let i = 0; i < pts.length; i++) {
    const a = pts[i];
    const b = pts[(i + 1) % pts.length];
    const cost = haversineKm(a, p) + haversineKm(p, b) - haversineKm(a, b);
    if (cost < bestCost) {
      bestCost = cost;
      best = i + 1;
    }
  }
  return [...pts.slice(0, best), p, ...pts.slice(best)];
}
