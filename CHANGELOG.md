# Changelog

Each release has the app (APK below the release on GitHub) and the alert server (`ghcr.io/ap-andersson/sky-alert`, same version). The section for a version is used as its release notes.

## v0.1.12

### App
- **Side panel on tablets and phones in landscape**: on wide screens the selected aircraft opens in a panel on the left, like tar1090's sidebar, instead of the bottom sheet. Everything is in one scrollable panel; ✕ closes it. The map makes room for it and keeps its middle, the nav bar stays centred in the map area, and a plane near the edge is moved into view.
- **Map only**: a new button above Layers hides everything but the map (system bars, nav bar, buttons and pills). Aircraft can still be tapped. Leave with the same button, now faint in the corner, or Back.
- **Long press Radio** in the nav bar to play or pause the radio without leaving the tab you're on. It starts the live stream if nothing is loaded.
- Radio, Alerts, History and Settings are at most 640 dp wide and centred on tablets, instead of stretching across the screen.

### Server (sky-alert)
- No changes.

## v0.1.11

### App
- No changes.

### Server (sky-alert)
- **Devices are no longer dropped during a short ntfy outage.** A reverse proxy in front of ntfy can answer 404 while ntfy restarts, and sky-alert took that as the device having unsubscribed and removed it. Now a device is only removed after its push address has answered 404 for at least an hour (410 Gone still removes it at once), and an alert that hits a 404 is retried and shown as failed instead of quietly lost.

## v0.1.10

### App
- **Retuned aircraft icon sizes**: light aircraft, turboprops, drones and unknown types are smaller, bizjets a little bigger, and wide-bodies and four-engine jets a touch smaller.
- **Labels sit closer to their aircraft**: half the gap they had before.

### Server (sky-alert)
- No changes.

## v0.1.9

### App
- **Plain `http://` server addresses work**, such as a receiver at `http://192.168.1.10/tar1090` on your home network. Before, only HTTPS was allowed.

### Server (sky-alert)
- **Restarts carry on**: what was notified and which notifications are live are saved in the database, so restarting or upgrading sky-alert no longer notifies again for aircraft that are still around, and notifications already on the phone still get updated and marked out of range.
- Alert notifications start with 🟢 while the aircraft is heard and 🔴 once it's out of range (instead of "Out of range" in front of the title). The text is reordered: the aircraft (type · registration), the route, the numbers, and "Last seen" last.

## v0.1.8

### App
- **New app icon**: the control tower in the colours of the app's dark theme, with a soft blue glow. With themed icons on, it shows as a plain tower. Based on Lucide's `tower-control` (ISC).
- **Map is in the middle of the bar**: Radio, Alerts, Map, History, Settings.
- **Filters moved to the map**: a round button under the layers button, blue when a filter is on. The filter pill at the bottom still opens them too.

### Server (sky-alert)
- No changes.

## v0.1.7

### App
- The trail length, heading line and altitude band sliders now keep the value you set. They often saved the previous one, especially after a quick drag or a tap.
- Clean-up after a code review: unused code removed and duplicated code shared. Nothing else should look or work differently.

### Server (sky-alert)
- Clean-up: code the old web UI left behind is removed. No change in behaviour.

## v0.1.6

### App
- **A map in alert notifications**: expand an alert to see where the aircraft is, with its last minutes of track and the plane in its altitude colour, in your map style. The alert itself still shows at once; the map is added a few seconds later, silently, and is redrawn with each update.
- Opening an aircraft from a notification or the search zooms out further, so you see more of the region around it.

### Server (sky-alert)
- Alert and update pushes include the aircraft's position, track and altitude, for the map. Older app versions ignore them.

## v0.1.5

### App
- **Airline names** in the aircraft sheet: the airline under the callsign (e.g. "Scandinavian Airlines System"), and its radio callsign and country in the details. The list comes from your tar1090 (its `operators.js`, the same one tar1090 uses), is kept on the phone, and is downloaded again only when tar1090's database is updated.
- More aircraft types get their own icon: the P-8 Poseidon and E-7 Wedgetail, and piston twins such as the Partenavia P68, Beech 95 and Cessna 310–421.
- Settings → Unrecognised aircraft types leaves out types the app has learned since they were listed.

### Server (sky-alert)
- No changes.

## v0.1.4

### App
- **Climbing or descending**: the altitude in map labels gets ▲ or ▼. It's smoothed, so small corrections in level flight don't make it come and go: it takes 400 ft/min to show and 6 seconds before a change shows. The aircraft sheet uses the same.
- The *Vertical rate* label field shows the rate itself, like `+1200fpm`.
- **Aircraft colours match tar1090**: the same altitude colour scale as tar1090's default.
- **Back from a History track goes back to History**, which keeps your search and scroll position. The ✕ on the track's banner still just closes it.
- Opening an aircraft from a notification or the search zooms in less, so you see more of the area around it.
- An aircraft that sends `@@@@@@@@` as its callsign is shown without one, as in tar1090.

### Server (sky-alert)
- **sky-alert now lives in this repository** (`server/`) and is published as `ghcr.io/ap-andersson/sky-alert` for amd64 and arm64.
- It serves Sky App only: the old web UI, its rules and ntfy-topic delivery are gone, and a small status page on the local network takes their place. Upgrading removes the old web rules from the database; rules saved from the app are kept.
- **Alerts wait for a stable match**: a match has to hold for 5 seconds and over 3 different positions before it notifies, so one bad position no longer sends an alert. `SKYALERT_CONFIRM` changes the time (`0`: at once).
- Failed pushes and test notifications are logged.

## v0.1.3
- **Keep screen on** (Settings → Appearance), for a tablet used as a display.

## v0.1.2
- Asks before saving an alert that matches many aircraft right now.

## v0.1.1
- The selected aircraft shows its whole track, not just the last minutes.

## v0.1.0
- First release.
