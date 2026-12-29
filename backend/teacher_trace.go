package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"sync"
	"sync/atomic"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
)

// Only fixed labels enter this buffer. Never attach URLs, headers, payloads or errors.
type traceEvent struct {
	At   time.Time `json:"at"`
	Step string    `json:"step"`
}
type ownerTrace struct {
	mu     sync.Mutex
	events []traceEvent
}

func (p *progress) event(step string) {
	p.trace.mu.Lock()
	defer p.trace.mu.Unlock()
	if len(p.trace.events) == 64 {
		p.trace.events = p.trace.events[1:]
	}
	p.trace.events = append(p.trace.events, traceEvent{time.Now().UTC(), step})
}
func (p *progress) mark(stage string) {
	p.stage = stage // caller holds teacherAuth lock
	p.event(stage)
}
func (p *progress) snapshot() []traceEvent {
	p.trace.mu.Lock()
	defer p.trace.mu.Unlock()
	return append([]traceEvent(nil), p.trace.events...)
}

type traceKey struct{}
type requestTrace struct {
	id     uint64
	reason string
}

var sequence atomic.Uint64

func reason(r *http.Request, label string) {
	if t, ok := r.Context().Value(traceKey{}).(*requestTrace); ok {
		t.reason = label
	}
}

func traceRoute(path string) string {
	switch path {
	case discovery, "/.well-known/oauth-protected-resource":
		return "resource_metadata"
	case "/.well-known/oauth-authorization-server":
		return "issuer_metadata"
	case "/.well-known/openid-configuration":
		return "openid_metadata"
	case "/oauth/register":
		return "registration"
	case "/oauth/authorize":
		return "consent"
	case "/oauth/token":
		return "token"
	case "/teacher/mcp":
		return "mcp"
	case "/api/teacher-access":
		return "owner"
	}
	return ""
}
func traceHTTP(next http.Handler) http.Handler {
	return http.HandlerFunc(func(out http.ResponseWriter, r *http.Request) {
		route := traceRoute(r.URL.Path)
		if route == "" {
			next.ServeHTTP(out, r)
			return
		}
		method := r.Method
		switch method {
		case "GET", "POST", "DELETE", "HEAD", "OPTIONS":
		default:
			method = "other"
		}
		start := time.Now()
		tr := &requestTrace{id: sequence.Add(1), reason: "handled"}
		r = r.WithContext(context.WithValue(r.Context(), traceKey{}, tr))
		_, err := os.Stat("/var/lib/midi-trainer/probe-caddy-enabled")
		netClass := (&probeWindow{classify: err == nil}).network(r)
		log.Printf("teacher_http id=%d start %s %s network=%s", tr.id, method, route, netClass)
		status := 0
		pw := &probeWriter{out, func(code int) { status = code }}
		defer func() {
			log.Printf("teacher_http id=%d finish %s %s status=%d step=%s ms=%d canceled=%t", tr.id, method, route, status, tr.reason, time.Since(start).Milliseconds(), r.Context().Err() != nil)
		}()
		next.ServeHTTP(pw, r)
		pw.note(200)
	})
}

func traceRPC(next mcp.MethodHandler) mcp.MethodHandler {
	return func(ctx context.Context, method string, req mcp.Request) (mcp.Result, error) {
		label := method
		switch label {
		case "initialize", "notifications/initialized", "ping", "tools/list", "tools/call", "resources/list", "prompts/list":
		default:
			label = "other"
		}
		g, _ := ctx.Value(identity{}).(grant)
		var id uint64
		if tr, ok := ctx.Value(traceKey{}).(*requestTrace); ok {
			id = tr.id
		}
		record := func(step string) {
			log.Printf("teacher_rpc id=%d step=%s", id, step)
			if g.progress != nil {
				g.progress.event(step)
			}
		}
		record(label + "_start")
		result, err := next(ctx, method, req)
		tool, _ := result.(*mcp.CallToolResult)
		if err != nil || (tool != nil && tool.IsError) {
			record(label + "_failed")
		} else {
			record(label + "_ok")
		}
		return result, err
	}
}
