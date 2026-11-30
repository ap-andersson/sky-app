import type { AircraftView } from "./api";
import { compass, tar1090Link } from "./format";

interface Props {
  aircraft: AircraftView[];
  linkBase: string;
  ruleNames?: Record<string, string>;
  onCreateRule?: (a: AircraftView) => void;
}

export function AircraftTable({ aircraft, linkBase, ruleNames, onCreateRule }: Props) {
  return (
    <div class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th>Aircraft</th>
            <th>Type</th>
            <th>Route</th>
            <th class="num">Alt</th>
            <th class="num">Speed</th>
            <th>Squawk</th>
            <th class="num">Distance</th>
            {ruleNames && <th>Matches</th>}
            {onCreateRule && <th />}
          </tr>
        </thead>
        <tbody>
          {aircraft.map((a) => {
            const link = tar1090Link(linkBase, a.hex);
            const emergency = a.emergency && a.emergency !== "none";
            return (
              <tr key={a.hex} class={a.matches.length && ruleNames ? "hit" : ""}>
                <td>
                  <div class="ac-id">
                    {link ? (
                      <a href={link} target="_blank" rel="noopener">
                        {a.reg || a.callsign || a.hex.toUpperCase()}
                      </a>
                    ) : (
                      a.reg || a.callsign || a.hex.toUpperCase()
                    )}
                    {a.military && <span class="badge mil">MIL</span>}
                    {a.source === "mlat" && <span class="badge">MLAT</span>}
                  </div>
                  <div class="ac-sub mono">
                    {[a.callsign && a.reg ? a.callsign : "", a.hex.toUpperCase()].filter(Boolean).join(" · ")}
                  </div>
                </td>
                <td>
                  <span class="mono">{a.type ?? ""}</span>
                  {a.desc && <div class="ac-sub">{a.desc}</div>}
                </td>
                <td>
                  {a.route && (
                    <span
                      class={a.route.plausible ? "mono" : "mono muted"}
                      title={
                        (a.route.plausible ? "" : "Not plausible for the position. ") +
                        a.route.airports.map((p) => p.name || p.icao).join(" → ")
                      }
                    >
                      {a.route.plausible ? "" : "?? "}
                      {a.route.airports.map((p) => p.icao).join("-")}
                    </span>
                  )}
                  {a.route && <div class="ac-sub">{a.route.airports.map((p) => p.location || p.icao).join(" → ")}</div>}
                </td>
                <td class="num">{a.on_ground ? "ground" : a.alt != null ? a.alt.toLocaleString() : ""}</td>
                <td class="num">{a.gs != null ? Math.round(a.gs) : ""}</td>
                <td class={emergency || /^7[567]00$/.test(a.squawk ?? "") ? "mono danger" : "mono"}>
                  {a.squawk ?? ""}
                  {emergency && <div class="ac-sub">{a.emergency}</div>}
                </td>
                <td class="num">
                  {a.distance_km != null ? `${Math.round(a.distance_km)} km` : ""}
                  {a.bearing != null && a.distance_km != null ? ` ${compass(a.bearing)}` : ""}
                </td>
                {ruleNames && (
                  <td>
                    {a.matches.map((id) => (
                      <span class="badge rule">{ruleNames[id] ?? id}</span>
                    ))}
                  </td>
                )}
                {onCreateRule && (
                  <td>
                    <button class="btn small ghost" title="New rule for this aircraft" onClick={() => onCreateRule(a)}>
                      + Rule
                    </button>
                  </td>
                )}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
