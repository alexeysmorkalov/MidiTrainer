package main

import (
	"encoding/json"
	"testing"
)

func TestPieceLimits(t *testing.T) {
	for _, bars := range []int{1, 4, 5, 12, 64, 65} {
		e := &exercise{ID: "full", Revision: 1, Title: "Full", Hand: "both", Rhythm: "triplet", LeftRhythm: "triplet"}
		for i := 0; i < bars*12; i++ {
			e.Steps = append(e.Steps, step{[]int{60, 64, 67, 72}, 1})
			e.LeftSteps = append(e.LeftSteps, step{[]int{36, 40, 43, 48}, 1})
		}
		if e.valid() != (bars <= 64) || e.bars() != bars {
			t.Fatalf("bars %d", bars)
		}
		if bars == 64 {
			data, _ := json.Marshal(heartbeat{settings: settings{Task: "custom", Exercise: e, BPM: 60}})
			t.Logf("dense heartbeat %d bytes", len(data))
			if len(data) > lessonBodyLimit {
				t.Fatal("oversize heartbeat")
			}
		}
		e.Hand = "right"
		e.LeftSteps = nil
		e.LeftRhythm = ""
		e.Steps = e.Steps[1:]
		if e.valid() {
			t.Fatal("partial bar")
		}
	}
}

func TestPieceCapability(t *testing.T) {
	s := newExchange()
	var key [32]byte
	h := heartbeat{Tab: randomCommandID(), Window: randomCommandID(), Protocol: 1, settings: settings{Task: "pulse", BPM: 60}}
	s.syncStation(key, "POST", h, assignment{})
	e := &exercise{ID: "full", Revision: 1, Title: "Full", Hand: "left", Rhythm: "shuffle"}
	for range 12 * 8 {
		e.Steps = append(e.Steps, step{[]int{48}, 1})
	}
	a := assignment{ID: randomCommandID(), Tab: h.Tab, settings: settings{Task: "custom", Exercise: e, BPM: 60}}
	if !e.valid() || e.bars() != 12 || !a.validAction() {
		t.Fatal("bad score")
	}
	if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 409 {
		t.Fatal("accepted on old client")
	}
	h.Pieces, h.LessonModes = true, true
	s.syncStation(key, "POST", h, assignment{})
	a.Action, a.Window = "demo", h.Window
	for _, p := range []phrase{{0, 1, false}, {5, 4, false}, {1, 13, false}, {5, 0, true}} {
		a.phrase = p
		if a.validAction() {
			t.Fatal(p)
		}
	}
	a.phrase = phrase{5, 8, true}
	a.Repeats = 3
	if a.validAction() {
		t.Fatal("conflicting loop")
	}
	a.Repeats = 0
	if !a.validAction() || !a.cancellableStart() {
		t.Fatal("loop")
	}
	if _, code := s.syncStation(key, "PUT", heartbeat{}, a); code != 200 {
		t.Fatal(code)
	}
	h.settings, h.Done, h.Running, h.Demo = a.settings, a.ID, true, true
	s.syncStation(key, "POST", h, assignment{})
	if s.stations[key].Command.State != "pending" {
		t.Fatal("missing range acknowledged")
	}
	h.phrase = a.phrase
	s.syncStation(key, "POST", h, assignment{})
	if s.stations[key].Command.State != "applied" {
		t.Fatal("loop not acknowledged")
	}
}
