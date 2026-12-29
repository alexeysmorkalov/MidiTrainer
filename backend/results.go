package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"io"
	"net/http"
	"regexp"
	"slices"
	"sync"
	"time"

	"golang.org/x/time/rate"
)

// Temporary exchange for virtual input only. No account, index or disk storage.
const lifetime = 2 * time.Hour
const capacity = 256

type press struct {
	Note     int `json:"note"`
	Start    int `json:"startMs"`
	Duration int `json:"durationMs"`
	Velocity int `json:"velocity"`
}
type pedalChange struct {
	At    int `json:"atMs"`
	Value int `json:"value"`
}
type report struct {
	Source string        `json:"source"`
	Notes  []press       `json:"notes"`
	Pedal  []pedalChange `json:"pedal"`
}

func (r report) valid() bool {
	if r.Source != "virtual" || len(r.Notes) < 1 || len(r.Notes) > 100 || r.Pedal == nil || len(r.Pedal) > 100 {
		return false
	}
	const limit = 30 * 60 * 1000
	last := 0
	for _, n := range r.Notes {
		if n.Note < 48 || n.Note > 84 || n.Start < last || n.Start > limit || n.Duration < 0 || n.Duration > limit-n.Start || n.Velocity != 96 {
			return false
		}
		last = n.Start
	}
	last = 0
	for _, p := range r.Pedal {
		if p.At < last || p.At > limit || (p.Value != 0 && p.Value != 127) {
			return false
		}
		last = p.At
	}
	return true
}

type entry struct {
	body    []byte
	expires time.Time
}
type exchange struct {
	joins    *rate.Limiter
	stations map[[32]byte]*station
	sync.Mutex
	items      map[[32]byte]entry
	now        func() time.Time
	nextWrite  time.Time
	lessons    []savedLesson
	nextLesson time.Time
}

func newExchange() *exchange {
	return &exchange{joins: voiceLimiter(), stations: make(map[[32]byte]*station), items: make(map[[32]byte]entry), now: time.Now}
}

func (s *exchange) purge(now time.Time) {
	for k, st := range s.stations {
		ttl := 2 * time.Minute
		if st.voice != nil && st.voice.history != nil {
			ttl = lifetime
		}
		if now.Sub(st.Seen) >= ttl {
			delete(s.stations, k)
		}
	}
	s.lessons = slices.DeleteFunc(s.lessons, func(l savedLesson) bool { return !now.Before(l.result.Received.Add(lifetime)) })
	for k, v := range s.items {
		if !now.Before(v.expires) {
			delete(s.items, k)
		}
	}
}

var bearer = regexp.MustCompile("^Bearer [A-HJ-NP-Z2-9]{16}$")

func (s *exchange) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	auth := r.Header.Get("Authorization")
	if !bearer.MatchString(auth) {
		w.WriteHeader(401)
		return
	}
	key := sha256.Sum256([]byte(auth))
	var body []byte
	if r.Method == "POST" {
		if r.Header.Get("Content-Type") != "application/json" || r.Header.Get("Sec-Fetch-Site") == "cross-site" {
			w.WriteHeader(403)
			return
		}
		dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 12288))
		dec.DisallowUnknownFields()
		var data report
		if dec.Decode(&data) != nil || dec.Decode(new(any)) != io.EOF || !data.valid() {
			w.WriteHeader(400)
			return
		}
		body, _ = json.Marshal(data)
	} else if r.Method != "GET" {
		w.Header().Set("Allow", "GET, POST")
		w.WriteHeader(405)
		return
	}
	item, status := s.access(key, body)
	if status == 200 {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write(item)
		return
	}
	w.WriteHeader(status)
}

func (s *exchange) access(key [32]byte, body []byte) ([]byte, int) {
	s.Lock()
	defer s.Unlock()
	now := s.now()
	s.purge(now)
	old, found := s.items[key]
	if body == nil {
		if !found {
			return nil, 404
		}
		return old.body, 200
	}
	if found {
		if bytes.Equal(body, old.body) {
			return nil, 204
		}
		return nil, 409
	}
	if len(s.items) >= capacity || now.Before(s.nextWrite) {
		return nil, 429
	}
	s.nextWrite = now.Add(time.Second)
	s.items[key] = entry{body, now.Add(lifetime)}
	return nil, 201
}
