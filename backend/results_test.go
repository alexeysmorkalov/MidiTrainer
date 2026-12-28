package main

import (
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestExchange(t *testing.T) {
	now := time.Now()
	s := newExchange()
	s.now = func() time.Time { return now }
	handler := routes(s)
	const code = "Bearer ABCDEFGH23456789"
	const other = "Bearer ABCDEFGH23456788"
	const data = `{"source":"virtual","notes":[{"note":60,"startMs":0,"durationMs":100,"velocity":96}],"pedal":[]}`
	request := func(method, auth, body string, status int) {
		t.Helper()
		w := httptest.NewRecorder()
		r := httptest.NewRequest(method, "/api/virtual-results", strings.NewReader(body))
		r.Header.Set("Authorization", auth)
		r.Header.Set("Content-Type", "application/json")
		handler.ServeHTTP(w, r)
		if w.Code != status || w.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("got %d, want %d", w.Code, status)
		}
		if status == 200 && w.Body.String() != data {
			t.Fatal("unexpected report")
		}
	}
	request("GET", "", "", 401)
	request("POST", "", data, 401)
	for _, bad := range []string{data + data, strings.Replace(data, "virtual", "midi", 1), strings.Replace(data, "100", "-1", 1), strings.Repeat(" ", 13000) + data, strings.Replace(data, "60", "128", 1)} {
		request("POST", code, bad, 400)
	}
	request("POST", code, data, 201)
	request("POST", code, data, 204)
	request("POST", code, strings.Replace(data, "60", "61", 1), 409)
	request("POST", other, data, 429)
	request("GET", other, "", 404)
	request("GET", code, "", 200)
	now = now.Add(lifetime)
	request("GET", code, "", 404)
	if len(s.items) != 0 {
		t.Fatal("expired entry retained")
	}
}
