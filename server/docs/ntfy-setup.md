# Setting up ntfy for sky-alert

sky-alert sends its notifications to a self-hosted [ntfy](https://ntfy.sh) server, and the ntfy
Android app shows them on the phone. This guide covers:

- ntfy in Docker on a home server, behind a reverse proxy (`https://ntfy.example.com`)
- auth on, everything denied by default
- one user for the phone (read) and one token for sky-alert (write)

Check details against the official docs: <https://docs.ntfy.sh/install/> and
<https://docs.ntfy.sh/config/>.

## 1. Compose stack

On the home server:

```sh
mkdir -p ~/ntfy/{etc,cache,lib} && cd ~/ntfy
```

`compose.yml`:

```yaml
services:
  ntfy:
    image: binwiederhier/ntfy:latest   # pin a version tag from Docker Hub once it works
    container_name: ntfy
    command: serve
    user: "1000:1000"                  # your uid:gid, so it can write ./cache and ./lib
    environment:
      - TZ=Europe/Stockholm
    volumes:
      - ./etc:/etc/ntfy
      - ./cache:/var/cache/ntfy
      - ./lib:/var/lib/ntfy
    ports:
      - "2586:80"                      # for the reverse proxy and sky-alert on the LAN
    healthcheck:
      test: ["CMD-SHELL", "wget -q --tries=1 http://localhost:80/v1/health -O - | grep -Eo '\"healthy\"\\s*:\\s*true' || exit 1"]
      interval: 60s
      timeout: 10s
      retries: 3
      start_period: 40s
    restart: unless-stopped
```

If the reverse proxy runs on the same host, bind the port to localhost only
(`"127.0.0.1:2586:80"`). Note that sky-alert on hotbox then can't reach it on the LAN and has
to use the public URL.

## 2. Server config

`etc/server.yml`:

```yaml
base-url: "https://ntfy.example.com"   # the public URL. Must match what the phone uses.
listen-http: ":80"
behind-proxy: true                     # trust X-Forwarded-For (correct per-client rate limits)

cache-file: "/var/cache/ntfy/cache.db" # keeps messages so the phone can catch up after being offline
cache-duration: "24h"

auth-file: "/var/lib/ntfy/user.db"
auth-default-access: "deny-all"        # nothing readable or writable without credentials

enable-signup: false
enable-login: true

attachment-cache-dir: "/var/cache/ntfy/attachments"  # optional, needed only to upload files
```

No `upstream-base-url` is needed. That setting is only for iOS.

Start it:

```sh
docker compose up -d && docker compose logs -f ntfy
```

## 3. Users, access and a token

Run these on the home server. The passwords are prompted for and never put in a file.

```sh
# Admin, for the web UI and maintenance
docker compose exec ntfy ntfy user add --role=admin admin

# Phone user: may only read the sky-alert topic
docker compose exec ntfy ntfy user add phone
docker compose exec ntfy ntfy access phone sky-alert read-only

# sky-alert: may only write to the topic, and authenticates with a token
docker compose exec ntfy ntfy user add skyalert
docker compose exec ntfy ntfy access skyalert sky-alert write-only
docker compose exec ntfy ntfy token add skyalert      # prints tk_...
```

Keep the `tk_...` token out of git and out of chats. It goes in an env file on hotbox (`chmod 600`)
as `SKYALERT_NTFY_TOKEN`.

## 4. Reverse proxy

Requirements, whatever proxy serves `adsb.andynet.se`:

- HTTPS on `ntfy.example.com`, proxied to `http://<home-server>:2586`
- WebSocket upgrade allowed
- buffering off and long read timeouts (the app holds long-lived connections)
- `Host` and `X-Forwarded-For` passed through

nginx example:

```nginx
server {
    listen 443 ssl http2;
    server_name ntfy.example.com;
    # ssl_certificate ... (as for your other sites)

    location / {
        proxy_pass http://127.0.0.1:2586;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_buffering off;
        proxy_request_buffering off;
        proxy_connect_timeout 3m;
        proxy_send_timeout 3m;
        proxy_read_timeout 3m;
        client_max_body_size 0;
    }
}
```

Caddy: `ntfy.example.com { reverse_proxy <home-server>:2586 }` is enough.

## 5. Test from the command line

```sh
# Should FAIL (403): no credentials
curl -d "anonymous" https://ntfy.example.com/sky-alert

# Should work: the token is read from a file so it doesn't end up in shell history
curl -H "Authorization: Bearer $(cat ~/.ntfy-skyalert-token)" \
     -H "Title: sky-alert test" -H "Priority: high" -H "Tags: airplane" \
     -H "Click: https://adsb.andynet.se/" \
     -d "Hello from sky-alert" https://ntfy.example.com/sky-alert
```

## 6. Android app

1. Install **ntfy** from F-Droid or Google Play.
2. Settings → **Manage users** → add a user. Server `https://ntfy.example.com`, user `phone` and its password.
3. Main screen → **+** → topic `sky-alert`, tick **Use another server**, enter `https://ntfy.example.com`.
4. For a self-hosted server the app uses *instant delivery*: a foreground service with a constant
   connection, so there's a permanent "ntfy" notification. Hide it with Android's notification
   channel settings for that channel, not by turning off the app's notifications.
5. Settings → Apps → ntfy → Battery → **Unrestricted**, or alerts may be delayed while the phone sleeps.
6. Send the test from step 5. It should show up within a second or two.

## Security notes

- The server is public, so `auth-default-access: deny-all` and `enable-signup: false` matter. Don't relax them.
- Each credential can only do one thing: the phone can't publish, and the sky-alert token can't read.
- If the token leaks: `docker compose exec ntfy ntfy token remove skyalert tk_...` and create a new one.
- Back up `lib/user.db`. It holds the users and tokens.
