// Package frontend bundles the static client into the Go executable.
package frontend

import _ "embed"

//go:embed public/index.html
var Index []byte
