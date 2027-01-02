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
	a.Exercise = &exercise{"sample", 1, "До", "right", []step{{[]int{60}, 4}}, nil, "", ""}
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

func TestRemoteCommands(t *testing.T) {
	now := time.Now()
	s := newExchange()
	s.now = func() time.Time { return now }
	var key [32]byte
	h := heartbeat{Tab: strings.Repeat("a", 32), Protocol: 1, Source: "screen", settings: settings{Task: "pulse", BPM: 60}}
	a := assignment{ID: strings.Repeat("b", 32), Tab: h.Tab, settings: h.settings, Action: "demo", Window: strings.Repeat("c", 32)}
	req := func(method string, want int, state string) {
		t.Helper()
		body, code := s.syncStation(key, method, h, a)
		if code != want || !strings.Contains(string(body), state) {
			t.Fatalf("%s %d %s", method, code, body)
		}
	}
	req("POST", 200, "")
	req("PUT", 409, "")
	h.Window = a.Window
	req("POST", 200, "")
	req("PUT", 200, "pending")
	h.Ack = a.ID
	req("POST", 200, "pending")
	h.Running = true
	h.Demo = true
	h.Done = a.ID
	h.Window = strings.Repeat("d", 32)
	req("POST", 200, "applied")
	req("PUT", 200, "applied")
	a.ID = strings.Repeat("e", 32)
	a.Window = h.Window
	req("PUT", 409, "")
	a.Action = "stop"
	req("PUT", 200, "pending")
	h.Window = ""
	req("POST", 200, "cancelled")
	h.Window = a.Window
	h.Running = false
	h.Demo = false
	req("POST", 200, "")
	a.Action = "start"
	a.ID = strings.Repeat("f", 32)
	req("PUT", 200, "pending")
	now = now.Add(11 * time.Second)
	req("POST", 200, "expired")
	a.Action = "unknown"
	if a.validAction() {
		t.Fatal("unrecognized action accepted")
	}
}

func TestRepeatSupport(t *testing.T) {
	for _, supported := range []int{0, 8} {
		s := newExchange()
		var key [32]byte
		h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, MaxDemoPlays: 8, settings: settings{Task: "pulse", BPM: 65}}
		a := assignment{ID: randomCommandID(), Tab: h.Tab, Window: h.Window, settings: h.settings, Action: "demo", Repeats: 3}
		s.syncStation(key, "POST", h, assignment{})
		if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 200 {
			t.Fatal("submit")
		}
		h.MaxDemoPlays = supported
		h.Running = true
		h.Demo = true
		h.Done = a.ID
		h.DemoPlays = 1
		h.Window = randomCommandID()
		body, _ := s.syncStation(key, "POST", h, assignment{})
		if !strings.Contains(string(body), "cancelled") {
			t.Fatal("accepted incorrect playback count")
		}
	}
}

func TestPracticeStopDuringStart(t *testing.T) {
	for _, duet := range []bool{false, true} {
		checkStopDuringStart(t, duet)
	}
}
func checkStopDuringStart(t *testing.T, duet bool) {
	for _, consumed := range []bool{false, true} {
		s := newExchange()
		var key [32]byte
		h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, LessonModes: true, Practice: true, Duet: duet, settings: settings{Task: "pulse", BPM: 60}}
		report := func() command {
			b, _ := s.syncStation(key, "POST", h, assignment{})
			var r struct{ Command command }
			if err := json.Unmarshal(b, &r); err != nil {
				t.Fatal(err)
			}
			return r.Command
		}
		report()
		start := assignment{ID: randomCommandID(), Tab: h.Tab, Window: h.Window, settings: h.settings, Action: "demo", Mode: "practice"}
		start.BPM = 65
		if duet {
			start.Mode = ""
			start.Task = "custom"
			start.Exercise = &exercise{ID: "duet", Revision: 1, Title: "Две руки", Hand: "both", Steps: []step{{[]int{60}, 4}}, LeftSteps: []step{{[]int{36}, 4}}}
		}
		stop := assignment{ID: randomCommandID(), Tab: h.Tab, Window: h.Window, settings: h.settings, Action: "stop"}
		for _, a := range []assignment{start, stop} {
			if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 200 {
				t.Fatal(code)
			}
		}
		if consumed {
			h.Ack = start.ID
			h.Window = randomCommandID()
			h.settings = start.settings
			h.Mode = start.Mode
			h.Running = true
			h.Demo = true
		}
		c := report()
		if c.State != "pending" || c.ID != stop.ID || c.Window != h.Window || (!consumed && c.CancelStart != start.ID) {
			t.Fatal(c)
		}
		h.Running = false
		h.Mode = ""
		h.Demo = false
		h.Done = stop.ID
		h.Window = randomCommandID()
		if report().State != "applied" {
			t.Fatal("missing stop acknowledgement")
		}
		start.ID = randomCommandID()
		start.Window = h.Window
		if _, code := s.syncStation(key, "PUT", heartbeat{}, start); code != 200 {
			t.Fatal(code)
		}
		if _, code := s.syncStation(key, "PUT", heartbeat{}, stop); code != 409 {
			t.Fatal("stale stop")
		}
	}
}

func TestDuetCapability(t *testing.T) {
	s := newExchange()
	var key [32]byte
	h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, settings: settings{Task: "pulse", BPM: 60}}
	s.syncStation(key, "POST", h, assignment{})
	e := &exercise{ID: "duet", Revision: 1, Title: "Две руки", Hand: "both", Steps: []step{{[]int{60}, 4}}, LeftSteps: []step{{[]int{36}, 4}}}
	a := assignment{ID: randomCommandID(), Tab: h.Tab, Window: h.Window, settings: settings{Task: "custom", Exercise: e, BPM: 60}, Action: "demo", Guide: "left"}
	if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 409 {
		t.Fatal("old client accepted duet")
	}
	h.Duet = true
	s.syncStation(key, "POST", h, assignment{})
	if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 200 {
		t.Fatal("new client rejected duet")
	}
	h.Demo = true
	h.Running = true
	h.Done = a.ID
	h.settings = a.settings
	h.Guide = "right"
	b, _ := s.syncStation(key, "POST", h, assignment{})
	if strings.Contains(string(b), "applied") {
		t.Fatal("incorrect guide acknowledged")
	}
	a.Mode = "practice"
	if a.validAction() {
		t.Fatal("audible practice")
	}
	a.Guide = "none"
	if !a.validAction() {
		t.Fatal("silent practice")
	}
	a.Action = "start"
	a.Mode = ""
	a.Guide = ""
	if !a.validAction() {
		t.Fatal("valid scored action rejected")
	}
	if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 409 {
		t.Fatal("duet scored without support")
	}
}
