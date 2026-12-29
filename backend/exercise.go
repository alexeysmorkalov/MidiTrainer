package main

import (
	"regexp"
	"strings"
	"unicode"
	"unicode/utf8"
)

var exerciseID = regexp.MustCompile("^[a-z0-9][a-z0-9_-]{0,47}$")

type step struct {
	Notes []int `json:"notes"`
	Beats int   `json:"beats"`
}
type exercise struct {
	ID       string `json:"id"`
	Revision int    `json:"revision"`
	Title    string `json:"title"`
	Hand     string `json:"hand"`
	Steps    []step `json:"steps"`
	Rhythm   string `json:"rhythm,omitempty" jsonschema:"Omit for quarter-based durations. eighth or shuffle: two steps per quarter. triplet: three. With rhythm set every step has beats=1 including rests. Shuffle uses 2:1."`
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
		strings.IndexFunc(e.Title, unicode.IsControl) >= 0 || len(e.Steps) > 48 || division(e.Rhythm) == 0 {
		return false
	}
	base := 60
	if e.Hand == "left" {
		base = 48
	} else if e.Hand != "right" {
		return false
	}
	beats := 0
	played := false
	bar := 4 * division(e.Rhythm)
	for i, s := range e.Steps {
		if e.Rhythm != "" && s.Beats != 1 {
			return false
		}
		if e.Rhythm == "shuffle" && i%2 == 0 {
			s.Beats = 2
		}
		if (s.Beats != 1 && s.Beats != 2 && s.Beats != 4) || beats%bar+s.Beats > bar || s.Notes == nil || len(s.Notes) > 4 {
			return false
		}
		beats += s.Beats
		prev := base - 1
		for _, n := range s.Notes {
			if n <= prev || n > base+12 {
				return false
			}
			played = true
			prev = n
		}
	}
	return played && beats <= 4*bar && beats%bar == 0
}
