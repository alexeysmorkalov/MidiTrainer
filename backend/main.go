package main

import (
	"log"
	"net/http"
	"time"

	"github.com/alexeysmorkalov/MidiTrainer/frontend"
)

var revision = "dev"

func routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		_, _ = w.Write([]byte(revision))
	})
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-cache")
		_, _ = w.Write(frontend.Index)
	})
	return mux
}

func main() {
	srv := &http.Server{
		Addr:              "127.0.0.1:18080",
		Handler:           routes(),
		ReadHeaderTimeout: 5 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    16384,
	}
	log.Fatal(srv.ListenAndServe())
}
