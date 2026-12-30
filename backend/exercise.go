package main

import (
	"regexp"
	"strings"
	"unicode"
	"unicode/utf8"
)

const maxBars = 64
const lessonBodyLimit = 128 << 10

// Called on validated scores. Built-in tasks have three bars.
func (e *exercise) bars() int {
	if e == nil {
		return 3
	}
	if e.Rhythm == "shuffle" {
		return len(e.Steps) / 8
	}
	units := 0
	for _, s := range e.Steps {
		units += s.Beats
	}
	return units / (4 * max(1, division(e.Rhythm)))
}

var exerciseID = regexp.MustCompile("^[a-z0-9][a-z0-9_-]{0,47}$")

type step struct {
	Notes []int `json:"notes"`
	Beats int   `json:"beats"`
}
type exercise struct {
	ID         string `json:"id"`
	Revision   int    `json:"revision"`
	Title      string `json:"title"`
	Hand       string `json:"hand"`
	Steps      []step `json:"steps" jsonschema:"Right part for both, otherwise the selected hand."`
	LeftSteps  []step `json:"leftSteps,omitempty" jsonschema:"Required only for both. Independent left part of equal duration."`
	LeftRhythm string `json:"leftRhythm,omitempty" jsonschema:"Grid for leftSteps only. Omit for quarter units, or use eighth, triplet or shuffle."`
	Rhythm     string `json:"rhythm,omitempty" jsonschema:"Omit for quarter-based durations. eighth or shuffle: two steps per quarter. triplet: three. With rhythm set every step has beats=1 including rests. Shuffle uses 2:1."`
}

func division(rhythm string) int {
	switch rhythm {
	case "":
		return 1
	case "eighth":
		return 2
	case "triplet", "shuffle":
		return 3
	default:
		return 0
	}
}
func (e *exercise) valid() bool {
	if e == nil || !exerciseID.MatchString(e.ID) || e.Revision < 1 || e.Revision > 1000000 ||
		strings.TrimSpace(e.Title) == "" || utf8.RuneCountInString(e.Title) > 48 ||
		strings.IndexFunc(e.Title, unicode.IsControl) >= 0 || division(e.Rhythm) == 0 {
		return false
	}
	if e.Hand == "both" {
		right := partTicks(e.Steps, e.Rhythm, 48, 84)
		left := partTicks(e.LeftSteps, e.LeftRhythm, 36, 67)
		if len(left) == 0 || len(left) != len(right) {
			return false
		}
		for t, notes := range left {
			for _, n := range notes {
				for _, m := range right[t] {
					if n == m {
						return false
					}
				}
			}
		}
		return true
	}
	if e.LeftSteps != nil || e.LeftRhythm != "" {
		return false
	}
	if e.Hand == "left" {
		return partTicks(e.Steps, e.Rhythm, 48, 60) != nil
	}
	return e.Hand == "right" && partTicks(e.Steps, e.Rhythm, 60, 72) != nil
}

// Six ticks per quarter express both binary and ternary grids exactly.
func partTicks(steps []step, rhythm string, base, highest int) [][]int {
	if division(rhythm) == 0 || len(steps) > 12*maxBars {
		return nil
	}
	var ticks [][]int
	beats := 0
	played := false
	bar := 4 * division(rhythm)
	for i, s := range steps {
		if rhythm != "" && s.Beats != 1 {
			return nil
		}
		if rhythm == "shuffle" && i%2 == 0 {
			s.Beats = 2
		}
		if (s.Beats != 1 && s.Beats != 2 && s.Beats != 4) || beats%bar+s.Beats > bar || s.Notes == nil || len(s.Notes) > 4 {
			return nil
		}
		beats += s.Beats
		for range s.Beats * 6 / division(rhythm) {
			ticks = append(ticks, s.Notes)
		}
		prev := base - 1
		for _, n := range s.Notes {
			if n <= prev || n > highest {
				return nil
			}
			played = true
			prev = n
		}
	}
	if !played || beats > maxBars*bar || beats%bar != 0 {
		return nil
	}
	return ticks
}
