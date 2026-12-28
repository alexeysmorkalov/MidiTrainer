package main

import (
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRoutes(t *testing.T) {
	handler := routes(newExchange())
	for _, tc := range []struct {
		method, path string
		status       int
		contains     string
	}{
		{"GET", "/", 200, "MidiTrainer"},
		{"GET", "/", 200, "MIDI-монитор"},
		{"GET", "/lesson", 200, "Занятие"},
		{"GET", "/lesson.js", 200, "scheduleClicks"},
		{"GET", "/score.js", 200, "offsetsMs"},
		{"GET", "/app.js", 200, "requestMIDIAccess"},
		{"GET", "/monitor.js", 200, "class Monitor"},
		{"GET", "/style.css", 200, "#keyboard"},
		{"GET", "/src/app.ts", 404, ""},
		{"POST", "/app.js", 405, ""},
		{"GET", "/healthz", 200, revision},
		{"POST", "/healthz", 405, ""},
		{"GET", "/.git/config", 404, ""},
		{"GET", "/mcp", 405, ""},
	} {
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(tc.method, tc.path, nil)
		req.Host = "127.0.0.1:18080"
		handler.ServeHTTP(rec, req)
		if rec.Code != tc.status || !strings.Contains(rec.Body.String(), tc.contains) {
			t.Errorf("%s %s: %d %q", tc.method, tc.path, rec.Code, rec.Body.String())
		}
	}
}
