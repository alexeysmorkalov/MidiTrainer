package main

import (
	"log"
	"net/http"
	"time"

	"github.com/alexeysmorkalov/MidiTrainer/frontend"
)

var revision = "dev"

func routes(results *exchange) http.Handler {
	mux := http.NewServeMux()
	registerTeacher(mux, results)
	registerDiagnostics(mux, &diagnostics{tests: make(map[string]diagnostic), now: time.Now}, results)
	mux.Handle("/api/virtual-results", results)
	mux.HandleFunc("/api/lessons", results.lessonsAPI)
	mux.HandleFunc("/api/lesson-control", results.control)
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		_, _ = w.Write([]byte(revision))
	})
	for route, file := range map[string]string{
		"/{$}":           "index.html",
		"/style.css":     "style.css",
		"/results.js":    "results.js",
		"/lesson":        "lesson.html",
		"/lesson.js":     "lesson.js",
		"/instrument.js": "instrument.js",
		"/control.js":    "control.js",
		"/score.js":      "score.js",
		"/app.js":        "app.js",
		"/monitor.js":    "monitor.js",
	} {
		mux.HandleFunc("GET "+route, func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Cache-Control", "no-cache")
			http.ServeFileFS(w, r, frontend.Public, "public/"+file)
		})
	}
	return mux
}

func main() {
	results := newExchange()
	go func() {
		ticker := time.NewTicker(time.Minute)
		defer ticker.Stop()
		for now := range ticker.C {
			results.Lock()
			results.purge(now)
			results.Unlock()
		}
	}()
	var probe oauthProbe
	probe.listen()
	srv := &http.Server{
		Addr:              "127.0.0.1:18080",
		Handler:           traceHTTP(probe.wrap(routes(results))),
		ReadTimeout:       10 * time.Second,
		ReadHeaderTimeout: 5 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    16384,
	}
	log.Fatal(srv.ListenAndServe())
}
