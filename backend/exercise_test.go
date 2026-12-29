package main

import "testing"

func TestExercise(t *testing.T) {
	e := exercise{"basic", 1, "Гамма", "left", []step{{[]int{48, 52, 55}, 2}, {[]int{}, 2}}}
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
