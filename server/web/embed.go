// Package web embeds the built UI (web/dist, made by `npm run build`).
package web

import "embed"

// Dist is the built UI. It holds only .gitkeep until the UI has been built.
//
//go:embed all:dist
var Dist embed.FS
