// Command sky-alert watches an ultrafeeder/readsb aircraft.json and sends ntfy
// notifications when aircraft match rules set up in its web UI.
//
// Configuration is through environment variables:
//
//	SKYALERT_SOURCE_URL     aircraft.json to poll (default http://ultrafeeder/data/aircraft.json)
//	SKYALERT_POLL_INTERVAL  how often to poll (default 1s)
//	SKYALERT_MAX_SEEN       ignore aircraft not heard from for longer than this (default 60s)
//	SKYALERT_DATA_DIR       writable directory for sky-alert.db (default /data)
//	SKYALERT_LISTEN         address for the web UI (default :8000)
//	SKYALERT_RULES_FILE     JSON rules imported once, when the database has no rules yet
//	                        (default $SKYALERT_DATA_DIR/rules.json, if it exists)
//	SKYALERT_NTFY_URL       ntfy server, e.g. https://ntfy.example.com (required unless dry run)
//	SKYALERT_NTFY_TOPIC     default topic (default sky-alert)
//	SKYALERT_NTFY_TOKEN     ntfy access token (optional)
//	SKYALERT_LINK_BASE      tar1090 URL a notification opens (optional)
//	SKYALERT_HOME_LAT/LON   reference point for distance (default: the receiver, via r_dst)
//	SKYALERT_MAX_PER_MINUTE notifications per minute before the rest are summarised (default 10)
//	SKYALERT_HISTORY_DAYS   how long alert history is kept (default 90)
//	SKYALERT_MAP_STYLE_DARK / SKYALERT_MAP_STYLE_LIGHT  MapLibre style URLs for the region
//	                        map (default OpenFreeMap's dark and positron styles)
//	SKYALERT_DRY_RUN        true to log notifications instead of sending them
//	SKYALERT_PUSH           false to turn off Web Push for sky-app sync keys (default true).
//	                        The VAPID key pair is made once and kept in $SKYALERT_DATA_DIR/vapid.json
//	SKYALERT_PUSH_CONTACT   contact in the VAPID token (default the project's GitHub URL)
//	SKYALERT_KEY_IDLE_DAYS  delete sync keys without devices unused this long (default 180, 0 = never)
//	SKYALERT_ADMIN_VIA_PROXY true to serve the web UI and admin API to requests that came
//	                        through a reverse proxy. Off by default: only /api/v1/ is public.
//	SKYALERT_LOG_LEVEL      debug, info, warn or error (default info)
//
// Flags:
//
//	-check FILE   validate a JSON rules file and exit
//	-once         poll once, print what the stored rules match right now, send nothing
//	-test-notify  send one test notification and exit
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io/fs"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"
	_ "time/tzdata" // "last seen" times in local time, also in the distroless image (set TZ)

	"github.com/ap-andersson/sky-alert/internal/api"
	"github.com/ap-andersson/sky-alert/internal/monitor"
	"github.com/ap-andersson/sky-alert/internal/notify"
	"github.com/ap-andersson/sky-alert/internal/routes"
	"github.com/ap-andersson/sky-alert/internal/rules"
	"github.com/ap-andersson/sky-alert/internal/store"
	"github.com/ap-andersson/sky-alert/web"

	webpush "github.com/SherClockHolmes/webpush-go"
)

func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, "sky-alert:", err)
		os.Exit(1)
	}
}

func env(key, def string) string {
	if v, ok := os.LookupEnv(key); ok && v != "" {
		return v
	}
	return def
}

func envDuration(key string, def time.Duration) (time.Duration, error) {
	d, err := time.ParseDuration(env(key, def.String()))
	if err != nil || d <= 0 {
		return 0, fmt.Errorf("%s must be a positive duration like 10s", key)
	}
	return d, nil
}

func envInt(key string, def int) (int, error) {
	n, err := strconv.Atoi(env(key, strconv.Itoa(def)))
	if err != nil || n < 0 {
		return 0, fmt.Errorf("%s must be a whole number", key)
	}
	return n, nil
}

// version is set at build time with -ldflags "-X main.version=...".
var version = "dev"

type config struct {
	monitor.Config
	dataDir   string
	listen    string
	rulesFile string
	token     string

	push          bool
	pushContact   string
	adminViaProxy bool
}

func loadConfig() (*config, error) {
	c := &config{
		dataDir: env("SKYALERT_DATA_DIR", "/data"),
		listen:  env("SKYALERT_LISTEN", ":8000"),
		token:   env("SKYALERT_NTFY_TOKEN", ""),
	}
	c.rulesFile = env("SKYALERT_RULES_FILE", filepath.Join(c.dataDir, "rules.json"))
	c.SourceURL = env("SKYALERT_SOURCE_URL", "http://ultrafeeder/data/aircraft.json")
	c.NtfyURL = env("SKYALERT_NTFY_URL", "")
	c.Topic = env("SKYALERT_NTFY_TOPIC", "sky-alert")
	c.LinkBase = env("SKYALERT_LINK_BASE", "")
	c.MapStyleDark = env("SKYALERT_MAP_STYLE_DARK", "https://tiles.openfreemap.org/styles/dark")
	c.Icon = env("SKYALERT_NTFY_ICON", "")
	c.MapStyleLight = env("SKYALERT_MAP_STYLE_LIGHT", "https://tiles.openfreemap.org/styles/positron")
	switch u := env("SKYALERT_ROUTE_API", routes.DefaultURL); u {
	case "", "off", "false":
	default:
		c.Routes = routes.New(u, "sky-alert/"+version)
	}
	var err error
	if c.Poll, err = envDuration("SKYALERT_POLL_INTERVAL", time.Second); err != nil {
		return nil, err
	}
	if c.MaxSeen, err = envDuration("SKYALERT_MAX_SEEN", 60*time.Second); err != nil {
		return nil, err
	}
	if c.MaxPerMinute, err = envInt("SKYALERT_MAX_PER_MINUTE", 10); err != nil {
		return nil, err
	}
	days, err := envInt("SKYALERT_HISTORY_DAYS", 90)
	if err != nil {
		return nil, err
	}
	c.KeepHistory = time.Duration(days) * 24 * time.Hour
	if c.DryRun, err = strconv.ParseBool(env("SKYALERT_DRY_RUN", "false")); err != nil {
		return nil, errors.New("SKYALERT_DRY_RUN must be true or false")
	}
	lat, lon := env("SKYALERT_HOME_LAT", ""), env("SKYALERT_HOME_LON", "")
	if (lat == "") != (lon == "") {
		return nil, errors.New("set both SKYALERT_HOME_LAT and SKYALERT_HOME_LON, or neither")
	}
	if lat != "" {
		la, err1 := strconv.ParseFloat(lat, 64)
		lo, err2 := strconv.ParseFloat(lon, 64)
		if err1 != nil || err2 != nil || la < -90 || la > 90 || lo < -180 || lo > 180 {
			return nil, errors.New("SKYALERT_HOME_LAT/LON must be decimal degrees")
		}
		c.Home = &rules.LatLon{Lat: la, Lon: lo}
	}
	if c.Routes != nil {
		c.Routes.MaxSeen = c.MaxSeen
	}
	if c.push, err = strconv.ParseBool(env("SKYALERT_PUSH", "true")); err != nil {
		return nil, errors.New("SKYALERT_PUSH must be true or false")
	}
	c.pushContact = env("SKYALERT_PUSH_CONTACT", "https://github.com/ap-andersson/sky-alert")
	if c.adminViaProxy, err = strconv.ParseBool(env("SKYALERT_ADMIN_VIA_PROXY", "false")); err != nil {
		return nil, errors.New("SKYALERT_ADMIN_VIA_PROXY must be true or false")
	}
	idle, err := envInt("SKYALERT_KEY_IDLE_DAYS", 180)
	if err != nil {
		return nil, err
	}
	c.KeyIdle = time.Duration(idle) * 24 * time.Hour
	return c, nil
}

func readRulesFile(path string) (*api.Export, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	e, err := api.ParseImport(data)
	if err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	return e, nil
}

func run() error {
	check := flag.String("check", "", "validate a JSON rules `file` and exit")
	once := flag.Bool("once", false, "poll once, print current matches, send nothing")
	testNotify := flag.Bool("test-notify", false, "send a test notification and exit")
	testLive := flag.Bool("test-live", false, "send a test notification, update it, mark it out of range, and exit")
	testWait := flag.Duration("test-wait", 20*time.Second, "time between the -test-live steps")
	flag.Parse()

	var level slog.Level
	if err := level.UnmarshalText([]byte(env("SKYALERT_LOG_LEVEL", "info"))); err != nil {
		return errors.New("SKYALERT_LOG_LEVEL must be debug, info, warn or error")
	}
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: level})))

	if *check != "" {
		e, err := readRulesFile(*check)
		if err != nil {
			return err
		}
		lib := &rules.Library{Areas: map[string]rules.Region{}, Lists: map[string][]string{}}
		for _, a := range e.Areas {
			lib.Areas[a.ID] = a.Region
		}
		for _, l := range e.Lists {
			lib.Lists[l.ID] = l.Values
		}
		cs, err := rules.CompileAllWith(e.Rules, lib)
		if err != nil {
			return err
		}
		fmt.Printf("%s: %d rules (%d enabled), %d areas, %d lists, OK\n", *check, len(e.Rules), len(cs), len(e.Areas), len(e.Lists))
		return nil
	}

	cfg, err := loadConfig()
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	ntfy := &notify.Ntfy{BaseURL: cfg.NtfyURL, Token: cfg.token}
	if *testNotify {
		if cfg.NtfyURL == "" {
			return errors.New("SKYALERT_NTFY_URL is not set")
		}
		return monitor.New(cfg.Config, ntfy, nil).SendTest(ctx)
	}
	if *testLive {
		if cfg.NtfyURL == "" {
			return errors.New("SKYALERT_NTFY_URL is not set")
		}
		return monitor.New(cfg.Config, ntfy, nil).SendTestLive(ctx, *testWait, func(s string) { fmt.Println(s) })
	}
	if cfg.NtfyURL == "" && !cfg.DryRun {
		return errors.New("SKYALERT_NTFY_URL is required (or set SKYALERT_DRY_RUN=true)")
	}

	if err := os.MkdirAll(cfg.dataDir, 0o755); err != nil {
		return err
	}
	st, err := store.Open(filepath.Join(cfg.dataDir, "sky-alert.db"))
	if err != nil {
		return err
	}
	defer st.Close()

	if existing, err := st.Rules(ctx); err != nil {
		return err
	} else if len(existing) == 0 {
		e, err := readRulesFile(cfg.rulesFile)
		switch {
		case errors.Is(err, os.ErrNotExist):
		case err != nil:
			return err
		default:
			if err := api.Import(ctx, st, e); err != nil {
				return fmt.Errorf("importing %s: %w", cfg.rulesFile, err)
			}
			slog.Info("imported into an empty database", "file", cfg.rulesFile, "rules", len(e.Rules),
				"areas", len(e.Areas), "lists", len(e.Lists))
		}
	}

	mon := monitor.New(cfg.Config, ntfy, st)
	if err := mon.LoadRules(ctx); err != nil {
		return err
	}
	if cfg.push {
		pub, priv, err := loadVAPID(filepath.Join(cfg.dataDir, "vapid.json"))
		if err != nil {
			return err
		}
		mon.SetPusher(&notify.Pusher{
			VAPIDPublic: pub, VAPIDPrivate: priv, Subscriber: cfg.pushContact,
			Devices: func(ctx context.Context, owner string) ([]notify.PushDevice, error) {
				ds, err := st.Devices(ctx, owner)
				out := make([]notify.PushDevice, len(ds))
				for i, d := range ds {
					out[i] = notify.PushDevice{ID: d.ID, Endpoint: d.Endpoint, P256dh: d.P256dh, Auth: d.Auth}
				}
				return out, err
			},
			Gone: func(ctx context.Context, id string) {
				if err := st.DeleteDeviceByID(ctx, id); err != nil {
					slog.Error("removing device", "err", err)
				}
			},
		})
	}

	if *once {
		mon.PollOnce(ctx)
		ac := mon.Aircraft()
		n := 0
		for _, a := range ac {
			if len(a.Matches) > 0 {
				n++
				fmt.Printf("%-8s %-9s %-8s %-5s %v\n", a.Hex, a.Reg, a.Callsign, a.Type, a.Matches)
			}
		}
		fmt.Printf("%d aircraft, %d matching\n", len(ac), n)
		return nil
	}

	ui, err := fs.Sub(web.Dist, "dist")
	if err != nil {
		return err
	}
	srv := &http.Server{
		Addr:              cfg.listen,
		Handler:           (&api.Server{Store: st, Monitor: mon, UI: ui, AdminViaProxy: cfg.adminViaProxy}).Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	go func() {
		<-ctx.Done()
		sctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		srv.Shutdown(sctx)
	}()

	slog.Info("sky-alert started", "listen", cfg.listen, "source", cfg.SourceURL, "ntfy", cfg.NtfyURL,
		"dry_run", cfg.DryRun, "home_set", cfg.Home != nil, "push", cfg.push, "admin_via_proxy", cfg.adminViaProxy)
	monDone := make(chan struct{})
	go func() {
		defer close(monDone)
		mon.Run(ctx)
	}()
	if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		stop()
		<-monDone
		return err
	}
	<-monDone
	slog.Info("stopped")
	return nil
}

// loadVAPID reads the Web Push (VAPID) key pair, making and saving one on first start.
// Keep the file: devices registered with a public key expect messages signed with it.
func loadVAPID(path string) (pub, priv string, err error) {
	var k struct {
		Public  string `json:"public"`
		Private string `json:"private"`
	}
	data, err := os.ReadFile(path)
	switch {
	case err == nil:
		if err := json.Unmarshal(data, &k); err != nil || k.Public == "" || k.Private == "" {
			return "", "", fmt.Errorf("%s: not a VAPID key file", path)
		}
		return k.Public, k.Private, nil
	case !errors.Is(err, os.ErrNotExist):
		return "", "", err
	}
	k.Private, k.Public, err = webpush.GenerateVAPIDKeys()
	if err != nil {
		return "", "", err
	}
	data, _ = json.MarshalIndent(k, "", "  ")
	if err := os.WriteFile(path, data, 0o600); err != nil {
		return "", "", err
	}
	slog.Info("made a new VAPID key pair", "file", path)
	return k.Public, k.Private, nil
}
