package main

import (
	"encoding/json"
	"log"
	"net/http"
	"net/netip"
	"os"
	"os/signal"
	"strconv"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

// A window contains only counters. It is not associated with a particular user.
type probeWindow struct {
	mu       sync.Mutex
	counts   map[string]int
	until    time.Time
	classify bool
}
type oauthProbe struct{ current atomic.Pointer[probeWindow] }

func (p *oauthProbe) listen() {
	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGUSR1)
	go func() {
		for range signals {
			_, err := os.Stat("/var/lib/midi-trainer/probe-caddy-enabled")
			w := &probeWindow{counts: map[string]int{}, until: time.Now().Add(2 * time.Minute), classify: err == nil}
			if !p.current.CompareAndSwap(nil, w) {
				continue
			}
			time.AfterFunc(2*time.Minute, func() {
				p.current.CompareAndSwap(w, nil)
				w.mu.Lock()
				defer w.mu.Unlock()
				b, _ := json.Marshal(w.counts)
				log.Printf("oauth_probe %s", b)
			})
		}
	}()
}

func (w *probeWindow) network(r *http.Request) string {
	addr, err := netip.ParseAddrPort(r.RemoteAddr)
	labels := r.Header.Values("X-Midi-Probe")
	if w.classify && err == nil && addr.Addr().IsLoopback() && len(labels) == 1 {
		switch labels[0] {
		case "connector4", "other4", "ipv6":
			return labels[0]
		}
	}
	return "unknown"
}

type probeWriter struct {
	http.ResponseWriter
	record func(int)
}

func (w *probeWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }
func (w *probeWriter) note(code int) {
	if w.record != nil && code >= 200 {
		w.record(code)
		w.record = nil
	}
}
func (w *probeWriter) WriteHeader(code int)        { w.note(code); w.ResponseWriter.WriteHeader(code) }
func (w *probeWriter) Write(b []byte) (int, error) { w.note(200); return w.ResponseWriter.Write(b) }
func (w *probeWriter) Flush()                      { w.note(200); _ = http.NewResponseController(w.ResponseWriter).Flush() }

func (p *oauthProbe) wrap(next http.Handler) http.Handler {
	return http.HandlerFunc(func(out http.ResponseWriter, r *http.Request) {
		w := p.current.Load()
		if w == nil || r.Method != "POST" || !time.Now().Before(w.until) {
			next.ServeHTTP(out, r)
			return
		}
		var route string
		switch r.URL.Path {
		case "/oauth/authorize":
			route = "consent"
		case "/oauth/token":
			route = "token"
		case "/teacher/mcp":
			route = "mcp"
		default:
			next.ServeHTTP(out, r)
			return
		}
		prefix := "POST/" + route + "/" + w.network(r) + "/"
		pw := &probeWriter{out, func(code int) {
			w.mu.Lock()
			defer w.mu.Unlock()
			if time.Now().Before(w.until) {
				w.counts[prefix+strconv.Itoa(code)]++
			}
		}}
		next.ServeHTTP(pw, r)
		pw.note(200)
	})
}
