package main

// Velocity goals apply to one attempt, not to subsequent assignments or demos.
type velocityGoals struct {
	Left  *int `json:"left,omitempty" jsonschema:"Target MIDI velocity 1-127 for left hand."`
	Right *int `json:"right,omitempty" jsonschema:"Target MIDI velocity 1-127 for right hand."`
}

func validVelocity(v *int) bool { return v == nil || *v >= 1 && *v <= 127 }

func (a assignment) scoresDuet() bool { return a.duet() && a.Action == "start" }

func (h heartbeat) canScoreDuet() bool {
	return h.Duet && h.DuetScoring && h.Source == "midi"
}

type noteResult struct {
	Tick     int  `json:"tick"`
	Note     int  `json:"note"`
	Offset   *int `json:"offsetMs"`
	Velocity *int `json:"velocity"`
}

type extraTime struct {
	Tick   int  `json:"tick"`
	Offset *int `json:"offsetMs"`
}

type handResult struct {
	Goal   *int         `json:"targetVelocity,omitempty"`
	Notes  []noteResult `json:"notes"`
	Extras []extraTime  `json:"extras"`
}

type duetReport struct {
	Division   int         `json:"division"`
	Bars       int         `json:"bars"`
	Right      handResult  `json:"right"`
	Left       handResult  `json:"left"`
	Unassigned []extraTime `json:"unassigned"`
}

func (d duetReport) valid() bool {
	if (d.Division != 1 && d.Division != 2 && d.Division != 3 && d.Division != 6) || d.Bars < 1 || d.Bars > 4 {
		return false
	}
	limit := 4 * d.Bars * d.Division
	hits := 0
	validTime := func(n extraTime) bool {
		hits++
		return n.Tick >= 0 && n.Tick < limit && n.Offset != nil && *n.Offset >= -750 && *n.Offset <= 750
	}
	type key struct{ tick, note int }
	seen := map[key]bool{}
	for _, part := range []struct {
		hand      handResult
		low, high int
	}{{d.Right, 48, 84}, {d.Left, 36, 67}} {
		h := part.hand
		if !validVelocity(h.Goal) || len(h.Notes) == 0 || len(h.Notes) > 48*d.Bars {
			return false
		}
		counts := make([]int, limit)
		for _, n := range h.Notes {
			k := key{n.Tick, n.Note}
			if n.Tick < 0 || n.Tick >= limit || seen[k] || n.Note < part.low || n.Note > part.high {
				return false
			}
			if (n.Offset == nil) != (n.Velocity == nil) || !validVelocity(n.Velocity) {
				return false
			}
			if n.Offset != nil && !validTime(extraTime{n.Tick, n.Offset}) {
				return false
			}
			seen[k] = true
			counts[n.Tick]++
			if counts[n.Tick] > 4 {
				return false
			}
		}
		for _, n := range h.Extras {
			if !validTime(n) {
				return false
			}
		}
	}
	for _, n := range d.Unassigned {
		if !validTime(n) {
			return false
		}
	}
	return hits > 0 && hits <= 1000
}

const duetResultHelp = "For result.duet read right and left notes, extras and unassigned separately. Tick is zero-based, division ticks per beat, 4 beats per bar. Null offsetMs means missed, positive means late, tolerance ±80 ms. Compare velocity to targetVelocity only when present."
