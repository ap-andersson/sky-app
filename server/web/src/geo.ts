// Small spherical helpers. Points are [lat, lon] in degrees, as stored in rules.

const R = 6371; // km
const rad = Math.PI / 180;

export function haversineKm(a: [number, number], b: [number, number]): number {
  const dLat = (b[0] - a[0]) * rad;
  const dLon = (b[1] - a[1]) * rad;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(a[0] * rad) * Math.cos(b[0] * rad) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(h));
}

/** The point `km` away from `from` in direction `bearing` (degrees from north). */
export function destination(from: [number, number], bearing: number, km: number): [number, number] {
  const d = km / R;
  const b = bearing * rad;
  const lat1 = from[0] * rad;
  const lon1 = from[1] * rad;
  const lat2 = Math.asin(Math.sin(lat1) * Math.cos(d) + Math.cos(lat1) * Math.sin(d) * Math.cos(b));
  const lon2 = lon1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(lat1), Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
  return [lat2 / rad, ((lon2 / rad + 540) % 360) - 180];
}

/** A circle as a ring of points, for drawing. */
export function circleRing(center: [number, number], km: number, steps = 72): [number, number][] {
  const out: [number, number][] = [];
  for (let i = 0; i < steps; i++) out.push(destination(center, (360 * i) / steps, km));
  return out;
}
