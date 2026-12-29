package main

import (
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestLessonControl(t *testing.T) {
	now := time.Now()
	s := newExchange()
	s.now = func() time.Time { return now }
	handler := routes(s)
	owner := strings.Repeat("a", 64)
	tablet := fmt.Sprintf("%x", sha256.Sum256([]byte(owner)))
	tab := strings.Repeat("1", 32)
	id := strings.Repeat("2", 32)
	request := func(method, key string, body any, code int) string {
		t.Helper()
		raw, _ := json.Marshal(body)
		r := httptest.NewRequest(method, "/api/lesson-control", strings.NewReader(string(raw)))
		r.Header.Set("Authorization", "Bearer "+key)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != code || w.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("%s got %d expected %d", method, w.Code, code)
		}
		return w.Body.String()
	}
	h := heartbeat{Tab: tab, Source: "midi", settings: settings{Task: "pulse", BPM: 75}}
	a := assignment{Tab: tab, ID: id, settings: settings{Task: "transition", BPM: 90}}
	request("GET", "", nil, 401)
	request("POST", tablet, h, 200)
	request("GET", tablet, nil, 404)
	request("PUT", tablet, a, 404)
	request("GET", strings.Repeat("b", 64), nil, 404)
	request("PUT", owner, assignment{Tab: tab, ID: id, settings: settings{Task: "pulse", BPM: 250}}, 400)
	request("PUT", owner, a, 200)
	request("PUT", owner, a, 200)
	h.Running = true
	if !strings.Contains(request("POST", tablet, h, 200), "pending") {
		t.Fatal("missing order")
	}
	h.Tab = strings.Repeat("3", 32)
	request("POST", tablet, h, 409)
	h.Tab = tab
	h.Ack = id
	if !strings.Contains(request("POST", tablet, h, 200), "pending") {
		t.Fatal("wrong settings accepted")
	}
	h.Running = false
	h.settings = a.settings
	request("POST", tablet, h, 200)
	if !strings.Contains(request("PUT", owner, a, 200), "applied") {
		t.Fatal("lost ack")
	}
	b := a
	b.ID = strings.Repeat("4", 32)
	request("PUT", owner, b, 200)
	now = now.Add(11 * time.Second)
	if !strings.Contains(request("GET", owner, nil, 200), `"online":false`) {
		t.Fatal("stale tablet")
	}
	request("PUT", owner, a, 409)
	now = now.Add(time.Minute)
	if !strings.Contains(request("POST", tablet, h, 200), "expired") {
		t.Fatal("stale command")
	}
	request("PUT", owner, a, 409)
	now = now.Add(3 * time.Minute)
	request("GET", owner, nil, 404)

	h.Ack = ""
	request("POST", tablet, h, 200)
	a.Task = "custom"
	a.Exercise = &exercise{"sample", 1, "До", "right", []step{{[]int{60}, 4}}}
	request("PUT", owner, a, 409)
	h.Protocol = 1
	request("POST", tablet, h, 200)
	request("PUT", owner, a, 200)
	h.settings = a.settings
	h.Ack = a.ID
	h.Exercise.Revision = 2
	if !strings.Contains(request("POST", tablet, h, 200), "pending") {
		t.Fatal("wrong revision applied")
	}
	h.Exercise.Revision = 1
	if !strings.Contains(request("POST", tablet, h, 200), "applied") {
		t.Fatal("missing confirmation")
	}
}
