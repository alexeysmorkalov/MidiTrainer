// Package frontend bundles the static client into the Go executable.
package frontend

import "embed"

//go:embed public/index.html public/*.js public/style.css
var Public embed.FS
