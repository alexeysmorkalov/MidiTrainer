package main

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"html/template"
	"math/big"
	"net/http"
	"sync"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
	"golang.org/x/time/rate"
)

// Diagnostics have no reference to the lesson store or the tablet.
type diagnostic struct {
	ID      string    `json:"test_id"`
	Control string    `json:"control"`
	BPM     int       `json:"bpm"`
	Changes int       `json:"changes"`
	Expires time.Time `json:"expires_utc"`
}

type diagnostics struct {
	mu    sync.Mutex
	tests map[string]diagnostic
	now   func() time.Time
}

func diagnosticNumber() string {
	n, err := rand.Int(rand.Reader, big.NewInt(90000000))
	if err != nil {
		panic(err)
	}
	return fmt.Sprint(n.Int64() + 10000000)
}

// A zero tempo is a lookup. Each test expires independently of activity.
func (d *diagnostics) access(id string, bpm int) (diagnostic, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	now := d.now().UTC()
	for k, v := range d.tests {
		if !now.Before(v.Expires) {
			delete(d.tests, k)
		}
	}
	if id == "" && bpm == 0 {
		if len(d.tests) >= 256 {
			return diagnostic{}, errors.New("Лимит тестов. Попробуйте позже.")
		}
		for {
			id = diagnosticNumber()
			if _, exists := d.tests[id]; !exists {
				break
			}
		}
		d.tests[id] = diagnostic{ID: id, Control: diagnosticNumber(), BPM: 72, Expires: now.Add(15 * time.Minute)}
	}
	test, ok := d.tests[id]
	if !ok {
		return diagnostic{}, errors.New("Тест не найден или истёк. Откройте новый тест.")
	}
	if bpm != 0 && bpm != test.BPM {
		test.BPM = bpm
		test.Changes++
		for previous := test.Control; test.Control == previous; {
			test.Control = diagnosticNumber()
		}
		d.tests[id] = test
	}
	return test, nil
}

type readTest struct {
	ID string `json:"test_id,omitempty" jsonschema:"Eight digit test ID from the diagnostic page. Omit for a new synthetic sample."`
}
type writeTest struct {
	ID  string `json:"test_id"`
	BPM int    `json:"bpm"`
}

func (d *diagnostics) transport(s *exchange) http.Handler {
	server := mcp.NewServer(&mcp.Implementation{Name: "miditrainer-diagnostics", Version: "1.0.0"}, &mcp.ServerOptions{Capabilities: &mcp.ServerCapabilities{}})
	no := false
	mcp.AddTool(server, &mcp.Tool{
		Name:        "get_test_result",
		Title:       "Проверить тест MidiTrainer",
		Description: "Read synthetic diagnostic data only. Return test_id, control number, BPM, change count and expiry. Use the supplied test_id, or omit it for a fresh test at 72 BPM.",
		Annotations: &mcp.ToolAnnotations{ReadOnlyHint: true, OpenWorldHint: &no, DestructiveHint: &no},
	}, func(_ context.Context, _ *mcp.CallToolRequest, in readTest) (*mcp.CallToolResult, diagnostic, error) {
		result, err := d.access(in.ID, 0)
		return nil, result, err
	})
	mcp.AddTool(server, &mcp.Tool{
		Name:        "set_test_tempo",
		Title:       "Изменить тестовый темп",
		Description: "Set only the named temporary diagnostic test to 40–140 BPM. This never changes the tablet, metronome or lessons. Repeating the same tempo has no additional effect.",
		Annotations: &mcp.ToolAnnotations{IdempotentHint: true, OpenWorldHint: &no, DestructiveHint: &no},
		InputSchema: map[string]any{
			"type": "object", "additionalProperties": false, "required": []string{"test_id", "bpm"},
			"properties": map[string]any{
				"test_id": map[string]any{"type": "string", "pattern": "^[1-9][0-9]{7}$"},
				"bpm":     map[string]any{"type": "integer", "minimum": 40, "maximum": 140},
			},
		},
	}, func(_ context.Context, _ *mcp.CallToolRequest, in writeTest) (*mcp.CallToolResult, diagnostic, error) {
		result, err := d.access(in.ID, in.BPM)
		return nil, result, err
	})
	s.addVoiceTools(server)
	// Caddy connects over loopback with the original public Host. Check it
	// explicitly before replacing the SDK's loopback-only host check.
	return mcp.NewStreamableHTTPHandler(func(*http.Request) *mcp.Server { return server },
		&mcp.StreamableHTTPOptions{Stateless: true, JSONResponse: true, DisableLocalhostProtection: true, MaxRequestBodyBytes: lessonBodyLimit})
}

func registerDiagnostics(mux *http.ServeMux, d *diagnostics, s *exchange) {
	limiter := rate.NewLimiter(12, 40)
	protect := func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Cache-Control", "no-store")
			switch r.Host {
			case "midi.xxxxxxxl.ru:8443", "localhost:18080", "127.0.0.1:18080":
			default:
				w.WriteHeader(403)
				return
			}
			expected := "https://" + r.Host
			if r.Host != "midi.xxxxxxxl.ru:8443" {
				expected = "http://" + r.Host
			}
			if origin := r.Header.Get("Origin"); origin != "" && origin != "https://chatgpt.com" && origin != expected {
				w.WriteHeader(403)
				return
			}
			if !limiter.Allow() {
				w.Header().Set("Retry-After", "1")
				w.WriteHeader(429)
				return
			}
			next.ServeHTTP(w, r)
		})
	}
	mux.Handle("/mcp", protect(d.transport(s)))
	mux.Handle("GET /mcp-test", protect(http.HandlerFunc(d.page)))
}

func (d *diagnostics) page(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	test, err := d.access(id, 0)
	if err != nil {
		http.Error(w, err.Error(), 404)
		return
	}
	if id == "" {
		http.Redirect(w, r, "/mcp-test?id="+test.ID, 303)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Referrer-Policy", "no-referrer")
	_ = testPage.Execute(w, test)
}

var testPage = template.Must(template.New("test").Parse(`<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MidiTrainer · Проверка MCP</title><link rel="stylesheet" href="/style.css"><link rel="icon" href="data:,">
<style>main{max-width:620px;padding:5vh 0}section{padding:22px}strong{color:var(--mint);font-variant-numeric:tabular-nums}a{color:var(--mint)}p{line-height:1.6}</style></head>
<body><main><h1>Проверка MCP</h1>
<p>Только тестовые данные. Темп на планшете не изменится.</p>
<section>Передайте в ChatGPT только ID теста
<h1><strong>{{.ID}}</strong></h1>
<p>Контрольный номер <strong>{{.Control}}</strong><br>
Темп <strong>{{.BPM}} BPM</strong><br>
Изменений <strong>{{.Changes}}</strong></p>
<form action="/mcp-test"><input type="hidden" name="id" value="{{.ID}}"><button class="primary">Обновить показания</button></form></section>
<p>Сверьте номер с ответом ChatGPT. После смены темпа обновите показания. Номер сменится, счётчик увеличится на один.</p>
<footer>До {{.Expires.Format "15:04:05"}} UTC · <a href="/mcp-test">Новый тест</a></footer>
</main></body></html>`))
