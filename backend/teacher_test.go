package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestTeacherOAuth(t *testing.T) {
	t.Run("lesson", func(t *testing.T) { checkTeacherOAuth(t, false, false) })
	t.Run("pairing", func(t *testing.T) { checkTeacherOAuth(t, true, false) })
	t.Run("day", func(t *testing.T) { checkTeacherOAuth(t, true, true) })
}

func checkTeacherOAuth(t *testing.T, pairing, day bool) {
	s := newExchange()
	now := time.Now()
	s.now = func() time.Time { return now }
	handler := routes(s)
	owner := strings.Repeat("a", 64)
	key := teacherChannel(owner)
	h := heartbeat{Protocol: 1, Tab: randomCommandID(), Window: randomCommandID(), Source: "screen", Sharing: true, settings: settings{Task: "pulse", BPM: 65}}
	s.syncStation(key, "POST", h, assignment{})
	send := func(method, path, bearer, body string, want int) *httptest.ResponseRecorder {
		t.Helper()
		r := httptest.NewRequest(method, issuer+path, strings.NewReader(body))
		if bearer != "" {
			r.Header.Set("Authorization", "Bearer "+bearer)
		}
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("Accept", "application/json, text/event-stream")
		if path == "/oauth/authorize" || path == "/oauth/token" {
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
			r.Header.Set("Origin", issuer)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s got %d want %d %s", path, w.Code, want, w.Body.String())
		}
		return w
	}
	obj := func(w *httptest.ResponseRecorder) fields {
		t.Helper()
		var m fields
		if err := json.Unmarshal(w.Body.Bytes(), &m); err != nil {
			t.Fatal(err)
		}
		return m
	}
	if !strings.Contains(send("POST", "/teacher/mcp", "", "{}", 401).Header().Get("WWW-Authenticate"), discovery) {
		t.Fatal("missing discovery")
	}
	if obj(send("GET", discovery, "", "", 200))["resource"] != resource {
		t.Fatal("wrong resource")
	}
	send("POST", "/teacher/mcp", owner, "{}", 401)
	send("POST", "/oauth/register", "", `{"redirect_uris":["https://invalid.example/"]}`, 400)
	send("POST", "/oauth/register", "", `{"redirect_uris":["`+redirect+`"]}`, 201)
	send("POST", "/api/teacher-access", strings.Repeat("b", 64), `{"action":"pair","scope":"lesson.read"}`, 409)
	stage := func(key, want string) {
		if !pairing {
			return
		}
		t.Helper()
		got := obj(send("POST", "/api/teacher-access", key, `{"action":"status"}`, 200))
		if len(got) != 1 || got["stage"] != want {
			t.Fatalf("status %v, want %s", got, want)
		}
	}
	stage(owner, "unknown")
	authorize := func(scope string) fields {
		issued := obj(send("POST", "/api/teacher-access", owner, `{"action":"pair","debug_day":`+fmt.Sprint(day)+`,"retry":`+fmt.Sprint(pairing)+`,"scope":"`+scope+`"}`, 201))
		pair := issued["pair"].(string)
		if day {
			if issued["expires_in"] != float64(86400) {
				t.Fatal("pair TTL")
			}
			now = now.Add(23 * time.Hour)
		}
		stage(owner, "pair_issued")
		stage(strings.Repeat("b", 64), "unknown")
		v := randomID()
		callback, other := redirect, pluginRedirect
		if scope == bothScopes {
			callback, other = other, callback
		}
		p := url.Values{"client_id": {clientID}, "resource": {resource}, "scope": {scope}, "response_type": {"code"}, "state": {"one"}, "redirect_uri": {callback}, "code_challenge_method": {"S256"}, "code_challenge": {challenge(v)}}
		page := send("GET", "/oauth/authorize?"+p.Encode(), "", "", 200)
		if !strings.Contains(page.Body.String(), `<meta name="referrer" content="strict-origin">`) {
			t.Fatal("form POST must preserve Origin without exposing the authorization query")
		}
		p.Set("accept", "yes")
		p.Set("pair", pair)
		p.Set("redirect_uri", callback+"/bad")
		send("POST", "/oauth/authorize", "", p.Encode(), 400)
		p.Set("redirect_uri", callback)
		if scope == readScope {
			p.Set("scope", bothScopes)
			send("POST", "/oauth/authorize", "", p.Encode(), 400)
			p.Set("scope", scope)
		}
		w := send("POST", "/oauth/authorize", "", p.Encode(), 303)
		if pairing {
			old, err := url.Parse(w.Header().Get("Location"))
			if err != nil {
				t.Fatal(err)
			}
			w = send("POST", "/oauth/authorize", "", p.Encode(), 303)
			stale := url.Values{"client_id": {clientID}, "resource": {resource}, "grant_type": {"authorization_code"}, "redirect_uri": {callback}, "code_verifier": {v}, "code": {old.Query().Get("code")}}
			send("POST", "/oauth/token", "", stale.Encode(), 400)
		} else {
			send("POST", "/oauth/authorize", "", p.Encode(), 400)
		}
		stage(owner, "redirect_issued")
		location, err := url.Parse(w.Header().Get("Location"))
		if err != nil || !strings.HasPrefix(location.String(), callback+"?") || location.Query().Get("iss") != issuer || location.Query().Get("state") != "one" {
			t.Fatal("callback")
		}
		f := url.Values{"client_id": {clientID}, "redirect_uri": {callback}, "resource": {resource}, "grant_type": {"authorization_code"}, "code": {location.Query().Get("code")}, "code_verifier": {randomID()}}
		send("POST", "/oauth/token", "", f.Encode(), 400)
		stage(owner, "token_pkce")
		f.Set("code_verifier", v)
		f.Set("redirect_uri", other)
		send("POST", "/oauth/token", "", f.Encode(), 400)
		f.Set("redirect_uri", callback)
		f.Set("resource", issuer+"/mcp")
		send("POST", "/oauth/token", "", f.Encode(), 400)
		stage(owner, "token_resource")
		f.Set("resource", resource)
		if pairing {
			now = now.Add(2 * time.Minute)
			w = send("POST", "/oauth/authorize", "", p.Encode(), 303)
			next, err := url.Parse(w.Header().Get("Location"))
			if err != nil {
				t.Fatal(err)
			}
			f.Set("code", next.Query().Get("code"))
		}
		resp := obj(send("POST", "/oauth/token", "", f.Encode(), 200))
		send("POST", "/oauth/token", "", f.Encode(), 400)
		stage(owner, "token_issued")
		if day && resp["expires_in"] != float64(86400) {
			t.Fatal("token TTL")
		}
		if pairing {
			send("POST", "/oauth/authorize", "", p.Encode(), 400)
		}
		return resp
	}
	rpc := func(token, method, params string) string {
		return send("POST", "/teacher/mcp", token, fmt.Sprintf(`{"jsonrpc":"2.0","id":1,"method":%q,"params":%s}`, method, params), 200).Body.String()
	}
	read := authorize(readScope)["access_token"].(string)
	list := rpc(read, "tools/list", "{}")
	if pairing {
		stage(owner, "mcp_received")
		history := send("POST", "/api/teacher-access", owner, `{"action":"trace"}`, 200).Body.String()
		for _, label := range []string{"pair_issued", "consent_received", "redirect_issued", "token_received", "token_pkce", "token_resource", "token_issued", "mcp_received", "tools/list_ok"} {
			if !strings.Contains(history, label) {
				t.Fatal("missing trace", label)
			}
		}
		if day {
			now = now.Add(24*time.Hour - time.Second)
			rpc(read, "tools/list", "{}")
			now = now.Add(time.Second)
			send("POST", "/teacher/mcp", read, "{}", 401)
			return
		}
		now = now.Add(12 * time.Hour)
		stage(owner, "unknown")
		s.syncStation(key, "POST", h, assignment{})
		pair := obj(send("POST", "/api/teacher-access", owner, `{"action":"pair","scope":"lesson.read","retry":true}`, 201))["pair"].(string)
		p := url.Values{"client_id": {clientID}, "resource": {resource}, "scope": {readScope}, "response_type": {"code"}, "redirect_uri": {redirect}, "code_challenge_method": {"S256"}, "code_challenge": {challenge(randomID())}, "pair": {pair}, "accept": {"yes"}}
		now = now.Add(9 * time.Minute)
		send("POST", "/oauth/authorize", "", p.Encode(), 303)
		now = now.Add(time.Minute)
		send("POST", "/oauth/authorize", "", p.Encode(), 400)
		return
	}

	for _, name := range []string{"get_lesson_status", "start_exercise", "stop_exercise", "get_result", "play_example", "set_exercise"} {
		if !strings.Contains(list, name) {
			t.Fatalf("missing %s", name)
		}
	}
	const call = "tools/call"
	const status = `{"name":"get_lesson_status","arguments":{}}`
	const start = `{"name":"start_exercise","arguments":{"request_id":"r1"}}`
	if out := rpc(read, call, status); !strings.Contains(out, `"online":true`) || strings.Contains(out, h.Window) {
		t.Fatal(out)
	}
	if out := rpc(read, call, start); !strings.Contains(out, `"isError":true`) {
		t.Fatal(out)
	}
	cred := authorize(bothScopes)
	token := cred["access_token"].(string)
	done := make(chan string, 1)
	go func() {
		for i := 0; i < 100; i++ {
			data, _ := s.syncStation(key, "POST", h, assignment{})
			var reply tabletStatus
			json.Unmarshal(data, &reply)
			if reply.Command != nil {
				h.Running = true
				h.Window = randomCommandID()
				h.Done = reply.Command.ID
				s.syncStation(key, "POST", h, assignment{})
				done <- h.Done
				return
			}
			time.Sleep(10 * time.Millisecond)
		}
		done <- ""
	}()
	out := rpc(token, call, start)
	id := <-done
	if id == "" || !strings.Contains(out, `"state":"applied"`) || !strings.Contains(out, id) {
		t.Fatal(out)
	}
	if !strings.Contains(rpc(token, call, start), id) {
		t.Fatal("retry")
	}
	l := lesson{ID: id, AssignmentID: id, Task: "pulse", BPM: 65, Offsets: make([]*int, 12)}
	s.saveLesson(key, l)
	result := `{"name":"get_result","arguments":{"attempt_id":"` + id + `"}}`
	if !strings.Contains(rpc(token, call, result), "received") {
		t.Fatal("result")
	}
	if !strings.Contains(rpc(read, call, result), `"isError":true`) {
		t.Fatal("different grant")
	}
	now = now.Add(16 * time.Minute)
	send("POST", "/teacher/mcp", token, "{}", 401)
	f := url.Values{"client_id": {clientID}, "grant_type": {"refresh_token"}, "resource": {resource}, "refresh_token": {cred["refresh_token"].(string)}}
	token = obj(send("POST", "/oauth/token", "", f.Encode(), 200))["access_token"].(string)
	send("POST", "/oauth/token", "", f.Encode(), 400)
	h.Tab = randomCommandID()
	s.syncStation(key, "POST", h, assignment{})
	if !strings.Contains(rpc(token, call, status), `"isError":true`) {
		t.Fatal("different tablet")
	}
	send("POST", "/api/teacher-access", owner, `{"action":"revoke"}`, 204)
	send("POST", "/teacher/mcp", token, "{}", 401)
}

func TestTeacherRejectsOtherOrigins(t *testing.T) {
	handler := routes(newExchange())
	for _, origin := range []string{"https://unrelated.example", ""} {
		r := httptest.NewRequest(http.MethodGet, issuer+discovery, nil)
		if origin != "" {
			r.Header.Set("Origin", origin)
		} else {
			r.Host = "unrelated.example"
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != 403 {
			t.Fatalf("unexpected %d", w.Code)
		}
	}
}

func TestConsentRejectsOpaqueAndForeignOrigins(t *testing.T) {
	handler := routes(newExchange())
	for _, origin := range []string{"null", "https://unrelated.example", "https://chatgpt.com", ""} {
		req := httptest.NewRequest("POST", issuer+"/oauth/authorize", strings.NewReader("accept=yes"))
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		req.Header.Set("Origin", origin)
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, req)
		if w.Code != http.StatusForbidden {
			t.Fatalf("origin %q: %d", origin, w.Code)
		}
	}
}
