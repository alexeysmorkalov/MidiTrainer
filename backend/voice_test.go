package main

import (
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestVoiceSession(t *testing.T) {
	s := newExchange()
	handler := routes(s)
	now := time.Now()
	s.now = func() time.Time { return now }
	key := digest(randomID())
	h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, Source: "screen", Sharing: true, settings: settings{Task: "pulse", BPM: 65}}
	beat := func() voiceReply {
		b, status := s.syncStation(key, "POST", h, assignment{})
		var reply struct{ Voice voiceReply }
		if status != 200 || json.Unmarshal(b, &reply) != nil {
			t.Fatal("heartbeat")
		}
		return reply.Voice
	}
	type answer struct {
		Result struct {
			IsError           bool
			StructuredContent fields
			Tools             []struct {
				Name        string
				InputSchema struct{ Properties fields }
			}
		}
		Error any
	}
	rpc := func(method, name string, args fields) answer {
		params := fields{}
		if name != "" {
			params = fields{"name": name, "arguments": args}
		}
		data, _ := json.Marshal(fields{"jsonrpc": "2.0", "id": 1, "method": method, "params": params})
		r := httptest.NewRequest("POST", issuer+"/mcp", strings.NewReader(string(data)))
		r.Header.Set("Accept", "application/json, text/event-stream")
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		var a answer
		if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &a) != nil {
			a.Error = "transport"
		}
		return a
	}
	call := func(name string, args fields, success bool) fields {
		t.Helper()
		v := rpc("tools/call", name, args)
		if success != (v.Error == nil && !v.Result.IsError) {
			t.Fatalf("unexpected %s response: %v", name, v.Error)
		}
		return v.Result.StructuredContent
	}
	tools := rpc("tools/list", "", nil).Result.Tools
	if len(tools) != 9 {
		t.Fatal(len(tools))
	}
	for _, tool := range tools {
		switch tool.Name {
		case "join_lesson", "get_test_result", "set_test_tempo":
			continue
		}
		if tool.InputSchema.Properties["session_id"] == nil {
			t.Fatalf("missing session id for %s", tool.Name)
		}
	}
	if beat().State != "" {
		t.Fatal("opt-in required")
	}
	h.Voice = randomCommandID()
	pin := beat().PIN
	if !voicePIN.MatchString(pin) || beat().PIN != pin {
		t.Fatal("unstable PIN")
	}
	s.stations[key].voice.pin = "0042"
	call("join_lesson", fields{"code": "42"}, false)
	call("join_lesson", fields{"code": "004a"}, false)
	login := call("join_lesson", fields{"code": "0042"}, true)
	id := login["session_id"].(string)
	call("join_lesson", fields{"code": "0042"}, false)
	if v := beat(); v.State != "connected" || v.PIN != "" {
		t.Fatal("not joined")
	}
	h.Joined = true
	auth := fields{"session_id": id}
	call("get_lesson_status", fields{"session_id": "0042"}, false)
	call("get_lesson_status", auth, true)
	demoArgs := fields{"session_id": id, "request_id": "listen", "repeats": 3}
	call("play_example", demoArgs, false) // old tablet
	h.MaxDemoPlays = 8
	beat()
	call("start_exercise", demoArgs, false)
	for _, n := range []int{-1, 0, 9} {
		call("play_example", fields{"session_id": id, "request_id": "bad", "repeats": n}, false)
	}
	order := func(name, req string, running, demo bool, options ...fields) fields {
		t.Helper()
		args := fields{"session_id": id, "request_id": req}
		if demo && len(options) == 0 {
			args["repeats"] = 3
		}
		if name == "set_exercise" {
			args["bpm"] = 72
		}
		for _, opt := range options {
			for k, v := range opt {
				args[k] = v
			}
		}
		ch := make(chan answer, 1)
		go func() { ch <- rpc("tools/call", name, args) }()
		for i := 0; i < 200; i++ {
			b, _ := s.syncStation(key, "GET", heartbeat{}, assignment{})
			var st tabletStatus
			json.Unmarshal(b, &st)
			if c := st.Command; c != nil && c.State == "pending" {
				h.settings = c.settings
				if c.Action == "" {
					h.Ack = c.ID
				} else {
					h.Done = c.ID
				}
				if c.Action != "tempo" {
					h.Window = randomCommandID()
				}
				h.Mode = c.Mode
				h.Running = running
				h.Demo = demo
				h.DemoPlays = c.Repeats
				beat()
				break
			}
			time.Sleep(10 * time.Millisecond)
		}
		v := (<-ch).Result.StructuredContent
		if v["state"] != "applied" {
			t.Fatal(name, v)
		}
		return v
	}
	order("set_exercise", "assign", false, false)
	shown := order("play_example", "listen", true, true)
	if shown["repeats"] != float64(3) || call("play_example", demoArgs, true)["command_id"] != shown["command_id"] {
		t.Fatal("demo replay")
	}
	if call("get_lesson_status", auth, true)["demo_plays"] != float64(3) {
		t.Fatal("demo count")
	}
	demoArgs["repeats"] = 2
	call("play_example", demoArgs, false)
	order("stop_exercise", "stop1", false, false)
	run := order("start_exercise", "start1", true, false)
	retry := call("start_exercise", fields{"session_id": id, "request_id": "start1"}, true)
	if retry["attempt_id"] != run["attempt_id"] {
		t.Fatal("duplicate start")
	}
	order("stop_exercise", "stop2", false, false)
	call("get_result", fields{"session_id": id, "attempt_id": run["attempt_id"]}, true)
	bass := exercise{ID: "bass", Title: "Бас", Revision: 1, Hand: "left", Rhythm: "shuffle"}
	for i := 0; i < 8; i++ {
		bass.Steps = append(bass.Steps, step{[]int{48}, 1})
	}
	call("play_example", fields{"session_id": id, "request_id": "old", "mode": "echo"}, false)
	call("set_exercise", fields{"session_id": id, "request_id": "old-grid", "exercise": bass}, false)
	h.LessonModes = true
	beat()
	call("play_example", fields{"session_id": id, "request_id": "right", "mode": "bass"}, false)
	e := order("play_example", "echo", true, true, fields{"mode": "echo", "exercise": bass})
	if e["repeats"] != float64(3) || h.Mode != "echo" {
		t.Fatal("echo")
	}
	order("stop_exercise", "stop-echo", false, false)
	order("play_example", "bass", true, true, fields{"mode": "bass"})
	if h.Mode != "bass" {
		t.Fatal("bass")
	}
	order("set_exercise", "tempo", true, true, fields{"bpm": 54})
	if h.BPM != 54 || h.Mode != "bass" {
		t.Fatal("tempo")
	}
	order("stop_exercise", "stop-bass", false, false)
	solo := fields{"session_id": id, "request_id": "solo", "mode": "practice", "bars": 3, "repeats": 4}
	call("play_example", solo, false)
	h.Practice = true
	beat()
	for _, v := range []int{0, 5} {
		call("play_example", fields{"session_id": id, "request_id": "bad-bars", "mode": "practice", "bars": v}, false)
	}
	call("play_example", fields{"session_id": id, "request_id": "mixed", "mode": "practice", "bars": 1, "exercise": bass}, false)
	result := order("play_example", "solo", true, true, solo)
	if h.Mode != "practice" || h.DemoPlays != 4 || result["command_id"] != call("play_example", solo, true)["command_id"] {
		t.Fatal("practice retry")
	}
	order("stop_exercise", "stop-solo", false, false)
	h.Window = ""
	beat()
	call("get_lesson_status", auth, false)
	now = now.Add(30 * time.Minute)
	h.Window = randomCommandID()
	beat()
	call("get_lesson_status", auth, true)
	h.Voice = ""
	h.Joined = false
	beat()
	call("get_lesson_status", auth, false)
	call("start_exercise", fields{"session_id": id, "request_id": "start2"}, false)
}

func TestVoiceJoinLimits(t *testing.T) {
	s := newExchange()
	for _, input := range []string{"", "012", "12345", "１２３４", "12 3", "abcd", "0000\n"} {
		if voicePIN.MatchString(input) {
			t.Fatal(input)
		}
	}
	if !voicePIN.MatchString("0000") || !voicePIN.MatchString("9999") {
		t.Fatal("range")
	}
	for i := 0; i < 5; i++ {
		if _, err := s.joinVoice("0000"); err != noVoice {
			t.Fatal("quota")
		}
	}
	if _, err := s.joinVoice("0000"); err == nil || !strings.Contains(err.Error(), "минуту") {
		t.Fatal("rate limit")
	}
}
