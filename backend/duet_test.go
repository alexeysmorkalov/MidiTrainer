package main

import (
	"encoding/json"
	"testing"
)

func TestDuetScoringRequiresLiveInput(t *testing.T) {
	s := newExchange()
	var key [32]byte
	h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, Duet: true, Source: "midi", Sharing: true, settings: settings{Task: "pulse", BPM: 60}}
	e := &exercise{ID: "both", Title: "Две руки", Revision: 1, Hand: "both", Steps: []step{{[]int{60}, 4}}, LeftSteps: []step{{[]int{36}, 4}}}
	a := assignment{ID: randomCommandID(), Tab: h.Tab, Window: h.Window, Action: "start", settings: settings{Task: "custom", BPM: 60, Exercise: e}}
	check := func(want int) {
		t.Helper()
		s.syncStation(key, "POST", h, assignment{})
		if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != want {
			t.Fatalf("got %d, want %d", code, want)
		}
	}
	check(409)
	h.DuetScoring = true
	h.Source = "screen"
	check(409)
	h.Source = "midi"
	check(200)
	h.Source = "screen"
	b, _ := s.syncStation(key, "POST", h, assignment{})
	var st tabletStatus
	if json.Unmarshal(b, &st) != nil || st.Command == nil || st.Command.State != "cancelled" {
		t.Fatal("lost input before start")
	}
	v := 128
	a.Goals = &velocityGoals{Left: &v}
	if a.validAction() {
		t.Fatal("velocity above 127")
	}
	v = 1
	if !a.validAction() {
		t.Fatal("single goal")
	}
	a.Action = "demo"
	if a.validAction() {
		t.Fatal("demo with goals")
	}
}

func TestDuetLessonValidation(t *testing.T) {
	zero, velocity := 0, 127
	d := duetReport{Division: 1, Bars: 1, Right: handResult{Notes: []noteResult{{0, 60, &zero, &velocity}}}, Left: handResult{Notes: []noteResult{{0, 36, nil, nil}}}}
	l := lesson{ID: randomCommandID(), Task: "custom", ExerciseID: "test", Revision: 1, BPM: 60, Source: "midi", Duet: &d}
	if !l.valid() {
		t.Fatal("partial performance")
	}
	l.Source = "screen"
	if l.valid() {
		t.Fatal("screen")
	}
	l.Source = "midi"
	d.Left.Notes[0].Note = 60
	if l.valid() {
		t.Fatal("shared key")
	}
	d.Left.Notes[0].Note = 36
	velocity = 0
	if l.valid() {
		t.Fatal("note off")
	}
	d.Right.Notes[0].Velocity = nil
	if l.valid() {
		t.Fatal("no velocity on hit")
	}
	d.Right.Notes[0].Offset = nil
	if l.valid() {
		t.Fatal("no input")
	}
}
