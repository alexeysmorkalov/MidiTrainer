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
}

func (e *exercise) valid() bool {
	if e == nil || !exerciseID.MatchString(e.ID) || e.Revision < 1 || e.Revision > 1000000 ||
		strings.TrimSpace(e.Title) == "" || utf8.RuneCountInString(e.Title) > 48 ||
		strings.IndexFunc(e.Title, unicode.IsControl) >= 0 || len(e.Steps) > 16 {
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
	for _, s := range e.Steps {
		if (s.Beats != 1 && s.Beats != 2 && s.Beats != 4) || beats%4+s.Beats > 4 || s.Notes == nil || len(s.Notes) > 4 {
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
	return played && beats <= 16 && beats%4 == 0
}
