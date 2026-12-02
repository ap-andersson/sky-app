import { defineConfig } from "vite";
import preact from "@preact/preset-vite";

// `npm run dev` serves the UI with hot reload and forwards /api to a running sky-alert.
// Point it elsewhere with SKYALERT_URL, e.g. SKYALERT_URL=http://hotbox.local:8000 npm run dev
const target = process.env.SKYALERT_URL ?? "http://127.0.0.1:8000";

export default defineConfig({
  plugins: [preact()],
  build: { outDir: "dist", emptyOutDir: true },
  server: { proxy: { "/api": { target, changeOrigin: true } } },
});
