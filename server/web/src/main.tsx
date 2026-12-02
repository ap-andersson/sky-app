import { render } from "preact";
import { App } from "./App";
import { applyTheme, loadSettings } from "./settings";
import "./style.css";

const settings = loadSettings();
applyTheme(settings.theme);
if (settings.theme === "auto") {
  window.matchMedia("(prefers-color-scheme: light)").addEventListener("change", () => applyTheme(loadSettings().theme));
}

render(<App />, document.getElementById("app")!);
