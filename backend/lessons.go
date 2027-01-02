package main

import (
	"crypto/sha256"
	"encoding/json"
	"io"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"
)

// Each expected onset records the timing of the correct attack, or null if missed.
type lesson struct {
	Duet         *duetReport `json:"duet,omitempty"`
	Rhythm       string      `json:"rhythm,omitempty"`
	AssignmentID string      `json:"assignmentId,omitempty"`
	ExerciseID   string      `json:"exerciseId,omitempty"`
	Revision     int         `json:"revision,omitempty"`
	Targets      []int       `json:"targets,omitempty"`
	Source       string      `json:"source,omitempty"`
	ID           string      `json:"id"`
	Task         string      `json:"task"`
	BPM          int         `json:"bpm"`
	Offsets      []*int      `json:"offsetsMs"`
	Extra        int         `json:"extra"`
	Wrong        int         `json:"wrong"`
	Received     time.Time   `json:"received"`
}
type savedLesson struct {
	key    [32]byte
	result lesson
}

var tokenPattern = regexp.MustCompile("^[a-f0-9]{64}$")
var idPattern = regexp.MustCompile("^[a-f0-9]{32}$")

func (l lesson) valid() bool {
	if l.Source != "" && l.Source != "screen" && l.Source != "midi" {
		return false
	}
	if l.AssignmentID != "" && !idPattern.MatchString(l.AssignmentID) {
		return false
	}
	if l.Duet != nil {
		return l.Source == "midi" && l.Task == "custom" && idPattern.MatchString(l.ID) &&
			exerciseID.MatchString(l.ExerciseID) && l.Revision >= 1 && l.Revision <= 1000000 && l.BPM >= 40 && l.BPM <= 140 &&
			l.Rhythm == "" && l.Targets == nil && l.Offsets == nil && l.Extra == 0 && l.Wrong == 0 && l.Duet.valid()
	}
	units := division(l.Rhythm)
	if units == 0 || (l.Rhythm != "" && l.Task != "custom") {
		return false
	}
	if l.Task == "custom" {
		if !exerciseID.MatchString(l.ExerciseID) || l.Revision < 1 || l.Revision > 1000000 || len(l.Targets) == 0 || len(l.Targets) > 16*units || len(l.Targets) != len(l.Offsets) {
			return false
		}
		prev := -1
		for _, beat := range l.Targets {
			if beat <= prev || beat >= 16*units || (l.Rhythm == "shuffle" && beat%3 == 1) {
				return false
			}
			prev = beat
		}
	} else if (l.Task != "pulse" && l.Task != "transition") || len(l.Offsets) != 12 || l.Revision != 0 || l.ExerciseID != "" || l.Targets != nil {
		return false
	}
	if !idPattern.MatchString(l.ID) ||
		l.BPM < 40 || l.BPM > 140 || l.Extra < 0 || l.Extra > 1000 || l.Wrong < 0 || l.Wrong > l.Extra {
		return false
	}
	for _, v := range l.Offsets {
		if v != nil && (*v < -750 || *v > 750) {
			return false
		}
	}
	return true
}

func (s *exchange) lessonsAPI(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || !tokenPattern.MatchString(token) {
		w.WriteHeader(401)
		return
	}
	// The tablet gets only the hexadecimal digest of the teacher's random secret.
	if r.Method == "GET" {
		key := teacherChannel(token)
		s.Lock()
		s.purge(s.now())
		list := []lesson{}
		for _, item := range s.lessons {
			if item.key == key {
				list = append(list, item.result)
			}
		}
		s.Unlock()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(list)
		return
	}
	if r.Method != "POST" {
		w.WriteHeader(405)
		return
	}
	if r.Header.Get("Content-Type") != "application/json" || r.Header.Get("Sec-Fetch-Site") == "cross-site" {
		w.WriteHeader(403)
		return
	}
	var l lesson
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, lessonBodyLimit))
	dec.DisallowUnknownFields()
	if dec.Decode(&l) != nil || dec.Decode(new(any)) != io.EOF || !l.valid() {
		w.WriteHeader(400)
		return
	}
	w.WriteHeader(s.saveLesson(sha256.Sum256([]byte(token)), l))
}

func (s *exchange) saveLesson(key [32]byte, l lesson) int {
	s.Lock()
	defer s.Unlock()
	now := s.now()
	s.purge(now)
	first, count := -1, 0
	for i, item := range s.lessons {
		if item.key != key {
			continue
		}
		if item.result.ID == l.ID {
			return 204
		}
		if first < 0 {
			first = i
		}
		count++
	}
	if now.Before(s.nextLesson) {
		return 429
	}
	if count >= 24 {
		s.lessons = slices.Delete(s.lessons, first, first+1)
	}
	if len(s.lessons) >= capacity {
		return 429
	}
	s.nextLesson = now.Add(time.Second)
	l.Received = now.UTC()
	s.lessons = append(s.lessons, savedLesson{key, l})
	return 201
}
