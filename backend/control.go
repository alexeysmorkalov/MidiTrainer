package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"reflect"
	"strings"
	"time"
)

// A tablet link can report state and acknowledge commands. Only the original
// teacher secret can address that link. No MCP diagnostic ID grants access.
func teacherChannel(secret string) [32]byte {
	digest := sha256.Sum256([]byte(secret))
	return sha256.Sum256([]byte(hex.EncodeToString(digest[:])))
}

type settings struct {
	Exercise *exercise `json:"exercise,omitempty"`
	Task     string    `json:"task"`
	BPM      int       `json:"bpm"`
}

func (s settings) valid() bool {
	if s.Task == "custom" {
		return s.Exercise.valid() && s.BPM >= 40 && s.BPM <= 140
	}
	return s.Exercise == nil && (s.Task == "pulse" || s.Task == "transition") && s.BPM >= 40 && s.BPM <= 140
}

const maxDemoPlays = 8

type phrase struct {
	From int  `json:"from_bar,omitempty"`
	To   int  `json:"to_bar,omitempty"`
	Loop bool `json:"loop,omitempty"`
}
type heartbeat struct {
	phrase
	DuetScoring  bool   `json:"duetScoring,omitempty"`
	Pieces       bool   `json:"pieces,omitempty"`
	Duet         bool   `json:"duet,omitempty"`
	Guide        string `json:"guide,omitempty"`
	Practice     bool   `json:"practice,omitempty"`
	LessonModes  bool   `json:"lessonModes,omitempty"`
	Mode         string `json:"mode,omitempty"`
	MaxDemoPlays int    `json:"maxDemoPlays,omitempty"`
	DemoPlays    int    `json:"demoPlays,omitempty"`
	Voice        string `json:"voice,omitempty"`
	Joined       bool   `json:"joined,omitempty"`
	Window       string `json:"window,omitempty"`
	Done         string `json:"done,omitempty"`
	Sharing      bool   `json:"sharing,omitempty"`
	Demo         bool   `json:"demo,omitempty"`
	Protocol     int    `json:"protocol,omitempty"`
	settings
	Tab     string `json:"tab"`
	Source  string `json:"source"`
	Running bool   `json:"running"`
	Ack     string `json:"ack"`
}
type assignment struct {
	Goals *velocityGoals `json:"velocityGoals,omitempty"`
	phrase
	Guide      string `json:"guide,omitempty"`
	stopTarget string // server snapshot, never accepted from the wire
	Bars       int    `json:"bars,omitempty"`

	Mode    string `json:"mode,omitempty"`
	Repeats int    `json:"repeats,omitempty"`
	Action  string `json:"action,omitempty"`
	Window  string `json:"window,omitempty"`
	settings
	Tab string `json:"tab"`
	ID  string `json:"id"`
}

func (a assignment) needsModes() bool {
	return a.Mode != "" || (a.Exercise != nil && a.Exercise.Rhythm != "")
}

func (a assignment) duet() bool { return a.Exercise != nil && a.Exercise.Hand == "both" }

func (a assignment) piece() bool {
	return a.phrase != (phrase{}) || a.Exercise.bars() > 4 && a.Bars == 0
}

func (a assignment) cancellableStart() bool {
	return a.Action == "demo" && (a.Mode == "practice" || a.duet() || a.piece())
}

func (a assignment) validAction() bool {
	if a.phrase != (phrase{}) {
		if a.Action != "demo" || a.Bars != 0 || a.Loop && a.Repeats != 0 {
			return false
		}
		if (a.From != 0 || a.To != 0) && (a.From < 1 || a.To < a.From || a.To > a.Exercise.bars()) {
			return false
		}
	}
	if a.piece() && (a.Action == "start" || a.Mode == "bass" || a.Mode == "echo") {
		return false
	}
	if g := a.Goals; g != nil && (!a.scoresDuet() || g.Left == nil && g.Right == nil || !validVelocity(g.Left) || !validVelocity(g.Right)) {
		return false
	}
	if a.Guide != "" {
		if !a.duet() || a.Action != "demo" || (a.Mode == "practice" && a.Guide != "none") {
			return false
		}
		switch a.Guide {
		case "both", "left", "right", "none":
		default:
			return false
		}
	}
	if a.Bars != 0 && (a.Mode != "practice" || a.Bars < 1 || a.Bars > 4) {
		return false
	}
	if a.Action == "tempo" {
		return a.Mode == "bass" && a.Repeats == 0 && idPattern.MatchString(a.Window) && a.Exercise != nil && a.Exercise.Hand == "left"
	}
	if a.Mode == "bass" && (a.Repeats != 0 || a.Exercise == nil || a.Exercise.Hand != "left") {
		return false
	}
	if a.Mode != "" && (a.Action != "demo" || (a.Mode != "echo" && a.Mode != "bass" && a.Mode != "practice")) {
		return false
	}
	if a.Repeats != 0 && (a.Action != "demo" || a.Repeats < 1 || a.Repeats > maxDemoPlays) {
		return false
	}
	switch a.Action {
	case "":
		return a.Window == ""
	case "start", "demo", "stop":
		return idPattern.MatchString(a.Window)
	default:
		return false
	}
}

type command struct {
	CancelStart string `json:"cancelStart,omitempty"`
	assignment
	Until time.Time `json:"until"`
	State string    `json:"state"`
}
type station struct {
	voice        *voiceLink
	pendingVoice *voiceLink
	voiceWindow  string
	Device       heartbeat `json:"device"`
	Seen         time.Time `json:"seen"`
	Command      *command  `json:"command,omitempty"`
	recent       []string
}

func (s *exchange) control(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || !tokenPattern.MatchString(token) {
		w.WriteHeader(401)
		return
	}
	var update heartbeat
	var order assignment
	key := teacherChannel(token)
	if r.Method != "GET" {
		if r.Header.Get("Content-Type") != "application/json" || r.Header.Get("Sec-Fetch-Site") == "cross-site" {
			w.WriteHeader(403)
			return
		}
		dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, lessonBodyLimit))
		dec.DisallowUnknownFields()
		switch r.Method {
		case "POST":
			key = sha256.Sum256([]byte(token))
			if dec.Decode(&update) != nil || (update.Voice != "" && (update.Protocol != 1 || !idPattern.MatchString(update.Voice))) || !update.settings.valid() || (update.Protocol != 0 && update.Protocol != 1) || (update.Task == "custom" && update.Protocol != 1) || !idPattern.MatchString(update.Tab) ||
				(update.Window != "" && (update.Protocol != 1 || !idPattern.MatchString(update.Window))) ||
				(update.Done != "" && !idPattern.MatchString(update.Done)) ||
				(update.Ack != "" && !idPattern.MatchString(update.Ack)) ||
				(update.Source != "screen" && update.Source != "midi" && update.Source != "waiting") {
				w.WriteHeader(400)
				return
			}
		case "PUT":
			if dec.Decode(&order) != nil || !order.validAction() || !order.settings.valid() || !idPattern.MatchString(order.Tab) || !idPattern.MatchString(order.ID) {
				w.WriteHeader(400)
				return
			}
		default:
			w.WriteHeader(405)
			return
		}
		if dec.Decode(new(any)) != io.EOF {
			w.WriteHeader(400)
			return
		}
	}
	body, status := s.syncStation(key, r.Method, update, order)
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	if body != nil {
		_, _ = w.Write(body)
	}
}

const onlineWindow = 10 * time.Second

func (s *exchange) syncStation(key [32]byte, method string, h heartbeat, a assignment) ([]byte, int) {
	return s.syncWithVoice(key, method, h, a, nil)
}
func (s *exchange) syncWithVoice(key [32]byte, method string, h heartbeat, a assignment, g *grant) ([]byte, int) {
	s.Lock()
	defer s.Unlock()
	if g != nil && g.Voice && !s.activeVoice(*g) {
		return nil, 409
	}
	var reply *voiceReply
	now := s.now().UTC()
	s.purge(now)
	st := s.stations[key]
	if st == nil {
		if method != "POST" {
			return nil, 404
		}
		if len(s.stations) >= capacity {
			return nil, 429
		}
		st = &station{}
		s.stations[key] = st
	}
	online := now.Sub(st.Seen) < onlineWindow
	if cmd := st.Command; cmd != nil && cmd.State == "pending" && !now.Before(cmd.Until) {
		cmd.State = "expired"
	}
	switch method {
	case "POST":
		if st.Device.Tab != h.Tab {
			if online {
				return nil, 409
			}
			*st = station{}
		}
		reply = s.updateVoice(st, h.Voice, h.Joined)
		h.Voice = ""
		h.Joined = false
		st.Device = h
		st.Seen = now
		if cmd := st.Command; cmd != nil && cmd.State == "pending" {
			same := reflect.DeepEqual(h.settings, cmd.settings)
			switch {
			case cmd.scoresDuet() && !h.canScoreDuet(), cmd.piece() && !h.Pieces, cmd.duet() && !h.Duet, cmd.Mode == "practice" && !h.Practice:
				cmd.State = "cancelled"
			case cmd.CancelStart != "" && h.Running && h.Demo && h.Ack == cmd.CancelStart && h.Window != "" && (st.pendingVoice == nil || st.pendingVoice == st.voice):
				// The tablet already consumed the superseded start. Follow only that run.
				cmd.Window = h.Window
				cmd.settings = h.settings
				cmd.CancelStart = ""
			case cmd.needsModes() && !h.LessonModes:
				cmd.State = "cancelled"
			case cmd.Repeats > 1 && h.MaxDemoPlays < cmd.Repeats:
				cmd.State = "cancelled"
			case st.pendingVoice != nil && st.pendingVoice != st.voice:
				cmd.State = "cancelled"
			case cmd.Action == "":
				if h.Ack == cmd.ID && same {
					cmd.State = "applied"
				} else if st.pendingVoice != nil && st.voiceWindow != h.Window {
					cmd.State = "cancelled"
				}
			case h.Done == cmd.ID && cmd.phrase == h.phrase && (cmd.Guide == "" || cmd.Guide == h.Guide) && cmd.Mode == h.Mode && (cmd.Repeats <= 1 || h.DemoPlays == cmd.Repeats) && (same || (cmd.Action == "stop" && reflect.DeepEqual(h.Exercise, cmd.Exercise) && h.Task == cmd.Task)) && h.Running == (cmd.Action != "stop") && h.Demo == (cmd.Action == "demo" || cmd.Action == "tempo"):
				cmd.State = "applied"
			case h.Window != cmd.Window:
				cmd.State = "cancelled"
			}
		}
	case "PUT":
		if a.scoresDuet() && !st.Device.canScoreDuet() || a.piece() && !st.Device.Pieces || a.duet() && !st.Device.Duet {
			return nil, 409
		}
		if a.Mode == "practice" && !st.Device.Practice {
			return nil, 409
		}
		if a.needsModes() && !st.Device.LessonModes {
			return nil, 409
		}
		if a.Repeats > 1 && st.Device.MaxDemoPlays < a.Repeats {
			return nil, 409
		}
		if !online || st.Device.Tab != a.Tab || (a.Task == "custom" && st.Device.Protocol != 1) {
			return nil, 409
		}
		if st.Command == nil || !reflect.DeepEqual(st.Command.assignment, a) {
			// A heartbeat may confirm the launch between bound() and this lock.
			if a.stopTarget != "" {
				if st.Command == nil || st.Command.ID != a.stopTarget || !st.Command.cancellableStart() {
					return nil, 409
				}
				if st.Command.State == "applied" && st.Device.Running && st.Device.Demo && st.Device.Ack == a.stopTarget {
					a.Window = st.Device.Window
					a.settings = st.Device.settings
				}
			}
			cancel := a.Action == "stop" && st.Command != nil && st.Command.State == "pending" && st.Command.cancellableStart() && st.Command.Window == a.Window
			var target string
			if cancel {
				target = st.Command.ID
			}
			if a.Action != "" && (st.Device.Window != a.Window || st.Device.Protocol != 1 ||
				!cancel && st.Device.Running != (a.Action == "stop" || a.Action == "tempo") ||
				(a.Action == "tempo" && (st.Device.Mode != "bass" || !reflect.DeepEqual(st.Device.Exercise, a.Exercise))) ||
				(a.Action == "stop" && !reflect.DeepEqual(st.Device.Exercise, a.Exercise))) {
				return nil, 409
			}
			if st.Command != nil && st.Command.State == "pending" && !cancel && !(a.Action == "stop" && st.Command.Action == "tempo") {
				return nil, 409
			}
			for _, id := range st.recent {
				if id == a.ID {
					return nil, 409
				}
			}
			st.recent = append(st.recent, a.ID)
			if len(st.recent) > 64 {
				st.recent = st.recent[1:]
			}
			ttl := 45 * time.Second
			if st.Device.Protocol == 1 {
				ttl = 90 * time.Second
			}
			if a.Action != "" {
				ttl = 10 * time.Second
			}
			st.pendingVoice = nil
			if g != nil && g.Voice {
				st.pendingVoice = st.voice
				st.voiceWindow = st.Device.Window
				ttl = 10 * time.Second
			}
			if a.Action == "tempo" {
				ttl = 15 * time.Second
			}
			st.Command = &command{target, a, now.Add(ttl), "pending"}
		}
	}
	if method == "POST" {
		body, _ := json.Marshal(struct {
			Command *command    `json:"command"`
			Now     time.Time   `json:"now"`
			Voice   *voiceReply `json:"voice,omitempty"`
		}{st.Command, now, reply})
		return body, 200
	}
	body, _ := json.Marshal(struct {
		*station
		Online bool `json:"online"`
	}{st, online})
	return body, 200
}
