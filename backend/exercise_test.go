package main

import "testing"

func TestExercise(t *testing.T) {
	e := exercise{"basic", 1, "Гамма", "left", []step{{[]int{48, 52, 55}, 2}, {[]int{}, 2}}, nil, "", ""}
	if !e.valid() {
		t.Fatal("valid left hand")
	}
	for _, steps := range [][]step{
		{{[]int{60, 60}, 4}}, {{[]int{61}, 4}}, {{[]int{47}, 4}}, {{[]int{}, 4}},
		{{[]int{60}, 2}}, {{[]int{60}, 1}, {[]int{60}, 4}, {[]int{60}, 2}, {[]int{60}, 1}},
		{{nil, 2}, {[]int{60}, 2}},
	} {
		e.Steps = steps
		if e.valid() {
			t.Fatalf("invalid %v", steps)
		}
	}
}

func TestSubdivisions(t *testing.T) {
	for rhythm, count := range map[string]int{"eighth": 8, "triplet": 12, "shuffle": 8} {
		e := exercise{ID: "test", Revision: 1, Title: "Тест", Hand: "left", Rhythm: rhythm}
		for i := 0; i < count*4; i++ {
			e.Steps = append(e.Steps, step{[]int{48}, 1})
		}
		if !e.valid() {
			t.Fatal(rhythm)
		}
		e.Steps = e.Steps[1:]
		if e.valid() {
			t.Fatal("incomplete", rhythm)
		}
		l := lesson{ID: randomCommandID(), Task: "custom", ExerciseID: "test", Revision: 1, BPM: 60, Rhythm: rhythm, Targets: []int{0, 2, 16*division(rhythm) - 1}, Offsets: make([]*int, 3)}
		if !l.valid() {
			t.Fatal("targets", rhythm)
		}
		l.Targets[2]++
		if l.valid() {
			t.Fatal("invalid offset grid")
		}
	}
}

func TestDuet(t *testing.T) {
	e := exercise{ID: "duet", Revision: 1, Title: "Две руки", Hand: "both", Steps: []step{{[]int{60, 77}, 2}, {[]int{}, 2}}, LeftSteps: []step{{[]int{36}, 4}}}
	if !e.valid() {
		t.Fatal("valid duet")
	}
	e.Rhythm = "eighth"
	e.Steps = nil
	for i := 0; i < 8; i++ {
		e.Steps = append(e.Steps, step{[]int{60 + i}, 1})
	}
	e.LeftRhythm = "triplet"
	e.LeftSteps = nil
	for i := 0; i < 12; i++ {
		e.LeftSteps = append(e.LeftSteps, step{[]int{36 + i}, 1})
	}
	if !e.valid() {
		t.Fatal("independent grids")
	}
	e.LeftSteps[1].Notes = []int{60}
	if e.valid() {
		t.Fatal("same key still held")
	}
	e.LeftSteps[1].Notes = []int{37}
	e.LeftSteps = e.LeftSteps[:11]
	if e.valid() {
		t.Fatal("incomplete second part")
	}
	e.LeftSteps = nil
	if e.valid() {
		t.Fatal("missing second part")
	}
	e.Hand = "right"
	if e.valid() {
		t.Fatal("orphaned rhythm")
	}
}
