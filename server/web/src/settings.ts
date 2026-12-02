// Per-browser UI settings, kept in localStorage. Same key and theme logic as the
// pre-paint script in index.html: keep the two in sync.

export type Theme = "auto" | "dark" | "light";
export interface Settings {
  theme: Theme;
}

const KEY = "sky-alert-settings";
const defaults: Settings = { theme: "dark" };

export function loadSettings(): Settings {
  try {
    const raw = localStorage.getItem(KEY);
    return raw ? { ...defaults, ...JSON.parse(raw) } : defaults;
  } catch {
    return defaults;
  }
}

export function saveSettings(s: Settings) {
  try {
    localStorage.setItem(KEY, JSON.stringify(s));
  } catch {
    // private mode: settings last for this page only
  }
}

export function applyTheme(theme: Theme) {
  const light =
    theme === "light" || (theme === "auto" && window.matchMedia("(prefers-color-scheme: light)").matches);
  const root = document.documentElement;
  if (light) root.dataset.theme = "light";
  else delete root.dataset.theme;
  document.querySelector('meta[name="theme-color"]')?.setAttribute("content", light ? "#eef1f6" : "#0f1117");
}
