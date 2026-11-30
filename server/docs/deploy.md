# Deploying sky-alert on hotbox

sky-alert runs on hotbox (Raspberry Pi 5) from `~/sky-alert`, next to ultrafeeder:

```
~/sky-alert/
  compose.yml       # copy of deploy/compose.yml
  sky-alert.env     # chmod 600, holds the ntfy token
  data/             # sky-alert.db, vapid.json (keep both)
  src/              # the source, rsynced from the repo
```

Update from a checkout:

```sh
rsync -a --delete --exclude .git --exclude bin --exclude data --exclude 'web/node_modules' \
  --exclude 'web/dist/*' --exclude '*.env' ./ hotbox:sky-alert/src/
scp deploy/compose.yml hotbox:sky-alert/compose.yml
ssh hotbox 'cd sky-alert && docker compose up -d --build'
```

The web UI is on `http://hotbox.andylocal.net:8090/` (LAN only).

## Public sync-key API (for sky-app)

Only `/api/v1/` is meant to be reachable from the internet, at `https://alerts.andynet.se`.
Traefik runs on the main server and forwards to hotbox. Add to Traefik's dynamic config,
using the same entry point and certificate resolver as the other routers there:

```yaml
http:
  routers:
    sky-alert:
      rule: "Host(`alerts.andynet.se`) && PathPrefix(`/api/v1/`)"
      entryPoints: [websecure]          # your HTTPS entry point
      service: sky-alert
      middlewares: [sky-alert-ratelimit]
      tls:
        certResolver: letsencrypt       # your resolver
  middlewares:
    sky-alert-ratelimit:
      rateLimit:
        average: 30                     # requests per second per client IP
        burst: 60
  services:
    sky-alert:
      loadBalancer:
        servers:
          - url: "http://hotbox.andylocal.net:8090"
```

Anything else on `alerts.andynet.se` gets Traefik's 404. As a second line of defence,
sky-alert answers the web UI and admin API only to requests *without* proxy headers
(`X-Forwarded-For` etc.), so even a too-wide router can't expose them. Leave
`SKYALERT_ADMIN_VIA_PROXY` off.

Check from outside the LAN (e.g. phone on mobile data):

```sh
curl https://alerts.andynet.se/api/v1/info         # JSON with vapid_public_key
curl -i https://alerts.andynet.se/api/status       # 404
```

## ntfy for UnifiedPush

sky-app gets its notifications through UnifiedPush, with the ntfy Android app as the
distributor and `ntfy.andynet.se` as the push server. sky-alert posts end-to-end encrypted
messages (Web Push, RFC 8291) to the device's `up…` topic without credentials, so with
`auth-default-access: deny-all` ntfy must allow anonymous writes to `up*` topics. The
phone's ntfy user must be able to read them:

```sh
docker compose exec ntfy ntfy access everyone 'up*' write-only
docker compose exec ntfy ntfy access phone 'up*' read-only
```

In the ntfy app: Settings → **Default server** → `https://ntfy.andynet.se`, so UnifiedPush
registrations land on your server rather than ntfy.sh.
