package main

import (
	"bytes"
	"encoding/json"
	"log"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestTraceRedaction(t *testing.T) {
	var b bytes.Buffer
	old := log.Writer()
	log.SetOutput(&b)
	defer log.SetOutput(old)
	h := traceHTTP(routes(newExchange()))
	for _, path := range []string{discovery, "/.well-known/oauth-authorization-server", "/oauth/register", "/oauth/authorize", "/oauth/token", "/teacher/mcp", "/api/teacher-access", "/mcp"} {
		r := httptest.NewRequest("POST", issuer+path+"?state=LEAK", strings.NewReader("code=LEAK"))
		r.Header.Set("Authorization", "Bearer LEAK")
		r.Header.Set("Cookie", "test=LEAK")
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		h.ServeHTTP(httptest.NewRecorder(), r)
	}
	if strings.Contains(b.String(), "LEAK") || strings.Contains(b.String(), "192.0.2.") || strings.Count(b.String(), " finish ") != 7 || !strings.Contains(b.String(), "step=unmatched_code") {
		t.Fatal("unexpected trace")
	}
}

func TestTraceBound(t *testing.T) {
	p := new(progress)
	p.event("old")
	for i := 0; i < 64; i++ {
		p.event("next")
	}
	events := p.snapshot()
	if len(events) != 64 || events[0].Step != "next" {
		t.Fatal("trace capacity")
	}
}

func TestOwnerTraceIsolation(t *testing.T) {
	s := newExchange()
	key := strings.Repeat("a", 64)
	s.syncStation(teacherChannel(key), "POST", heartbeat{Protocol: 1, Tab: randomCommandID(), Window: randomCommandID(), Source: "screen", Sharing: true, settings: settings{Task: "pulse", BPM: 65}}, assignment{})
	h := traceHTTP(routes(s))
	send := func(owner, action string, want int) string {
		r := httptest.NewRequest(http.MethodPost, issuer+"/api/teacher-access", strings.NewReader(`{"scope":"lesson.read","action":"`+action+`"}`))
		r.Header.Set("Authorization", "Bearer "+owner)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatal(w.Code)
		}
		return w.Body.String()
	}
	var pair struct{ Pair string }
	if json.Unmarshal([]byte(send(key, "pair", 201)), &pair) != nil || pair.Pair == "" {
		t.Fatal("pair")
	}
	data := send(key, "trace", 200)
	if !strings.Contains(data, "pair_issued") || strings.Contains(data, pair.Pair) || strings.Contains(data, key) {
		t.Fatal("owner trace")
	}
	send("", "trace", 401)
	if strings.Contains(send(strings.Repeat("b", 64), "trace", 200), "pair_issued") {
		t.Fatal("another owner")
	}
	send(key, "revoke", 204)
	if strings.Contains(send(key, "trace", 200), "pair_issued") {
		t.Fatal("revocation")
	}
}
