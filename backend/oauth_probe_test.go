package main

import (
	"net/http"
	"net/http/httptest"
	"reflect"
	"testing"
	"time"
)

func TestProbe(t *testing.T) {
	var p oauthProbe
	w := &probeWindow{counts: map[string]int{}, until: time.Now().Add(time.Minute)}
	h := p.wrap(http.HandlerFunc(func(out http.ResponseWriter, r *http.Request) {
		out.Header().Set("Location", "https://example.invalid/?code=SECRET")
		switch r.URL.Path {
		case "/oauth/authorize":
			out.WriteHeader(303)
		case "/teacher/mcp":
			out.(http.Flusher).Flush()
		default:
			out.WriteHeader(400)
		}
		out.Write([]byte("SECRET"))
	}))
	send := func(method, path, peer string, headers ...string) {
		r := httptest.NewRequest(method, path+"?code=SECRET", nil)
		r.RemoteAddr = peer
		for _, v := range headers {
			r.Header.Add("X-Midi-Probe", v)
		}
		out := httptest.NewRecorder()
		h.ServeHTTP(out, r)
		if out.Body.String() != "SECRET" {
			t.Fatal("response changed")
		}
	}
	const local = "127.0.0.1:1234"
	send("POST", "/oauth/token", local)
	p.current.Store(w)
	send("POST", "/oauth/authorize", local, "connector4")
	w.classify = true
	send("POST", "/oauth/token", local, "connector4")
	send("POST", "/oauth/token", local, "SECRET")
	send("POST", "/oauth/token", local, "connector4", "other4")
	send("POST", "/oauth/token", "192.0.2.1:1234", "connector4")
	send("POST", "/teacher/mcp", local, "ipv6")
	send("POST", "/mcp", local)
	send("GET", "/oauth/authorize", local)
	w.until = time.Now()
	send("POST", "/oauth/token", local)
	want := map[string]int{"POST/consent/unknown/303": 1, "POST/token/connector4/400": 1, "POST/token/unknown/400": 3, "POST/mcp/ipv6/200": 1}
	if !reflect.DeepEqual(w.counts, want) {
		t.Fatal(w.counts)
	}
}
