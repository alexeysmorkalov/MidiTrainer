package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestMCP(t *testing.T) {
	now := time.Now()
	d := &diagnostics{tests: make(map[string]diagnostic), now: func() time.Time { return now }}
	mux := http.NewServeMux()
	registerDiagnostics(mux, d, newExchange())
	const base = "https://midi.xxxxxxxl.ru:8443"
	send := func(method, path, body string, status int) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest(method, base+path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Accept", "application/json, text/event-stream")
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, req)
		if w.Code != status || w.Header().Get("Cache-Control") == "" {
			t.Fatalf("HTTP %d %v: %s", w.Code, w.Header(), w.Body.String())
		}
		return w
	}
	rpc := func(method, params string) string {
		return send("POST", "/mcp", fmt.Sprintf(`{"jsonrpc":"2.0","method":%q,"id":1,"params":%s}`, method, params), 200).Body.String()
	}
	if !strings.Contains(rpc("initialize", `{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"check","version":"1"}}`), "miditrainer-diagnostics") {
		t.Fatal("initialize")
	}
	send("POST", "/mcp", `{"jsonrpc":"2.0","method":"notifications/initialized"}`, 202)
	var list struct {
		Result struct{ Tools []struct{ Name string } }
	}
	if err := json.Unmarshal([]byte(rpc("tools/list", "{}")), &list); err != nil {
		t.Fatal(err)
	}
	tools := list.Result.Tools
	names := map[string]bool{}
	for _, tool := range tools {
		names[tool.Name] = true
	}
	if len(names) != 9 || !names["get_test_result"] || !names["set_test_tempo"] {
		t.Fatalf("tools %v", tools)
	}
	call := func(name, args string, success bool) diagnostic {
		t.Helper()
		body := rpc("tools/call", fmt.Sprintf(`{"name":%q,"arguments":%s}`, name, args))
		var response struct {
			Error  json.RawMessage
			Result struct {
				IsError           bool
				StructuredContent diagnostic
			}
		}
		if err := json.Unmarshal([]byte(body), &response); err != nil {
			t.Fatal(err)
		}
		if success != (response.Error == nil && !response.Result.IsError) {
			t.Fatal(body)
		}
		return response.Result.StructuredContent
	}
	path := send("GET", "/mcp-test", "", 303).Header().Get("Location")
	id := strings.TrimPrefix(path, "/mcp-test?id=")
	read := fmt.Sprintf(`{"test_id":%q}`, id)
	write := fmt.Sprintf(`{"test_id":%q,"bpm":76}`, id)
	first := call("get_test_result", read, true)
	independent := call("get_test_result", "{}", true)
	if first.ID != id || first.BPM != 72 || independent.ID == id || first.Control == "" {
		t.Fatal(first, independent)
	}
	for _, bad := range []string{"39", "141", "76.5", "null"} {
		call("set_test_tempo", strings.Replace(write, "76}", bad+"}", 1), false)
	}
	call("get_last_attempt", "{}", false)
	call("set_test_tempo", `{"bpm":76}`, false)
	next := call("set_test_tempo", write, true)
	if next.BPM != 76 || next.Changes != 1 || next.Control == first.Control || next != call("set_test_tempo", write, true) || next != call("get_test_result", read, true) {
		t.Fatal(next)
	}
	if !strings.Contains(send("GET", path, "", 200).Body.String(), next.Control) {
		t.Fatal("control mismatch")
	}
	if got, _ := d.access(independent.ID, 0); got.BPM != 72 {
		t.Fatal("tests not isolated")
	}
	now = now.Add(15 * time.Minute)
	call("get_test_result", read, false)
	call("set_test_tempo", write, false)
	send("GET", path, "", 404)
	send("POST", "/mcp", strings.Repeat("x", lessonBodyLimit+1), 413)
}

func TestDiagnosticGuards(t *testing.T) {
	handler := routes(newExchange())
	for _, tc := range []struct{ host, origin string }{
		{"untrusted.example", ""},
		{"midi.xxxxxxxl.ru:8443", "https://untrusted.example"},
	} {
		req := httptest.NewRequest("POST", "/mcp", nil)
		req.Host = tc.host
		req.Header.Set("Origin", tc.origin)
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, req)
		if w.Code != 403 {
			t.Fatal(w.Code)
		}
	}
}
