package main

import (
	"encoding/json"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func TestTeacherHTTPS(t *testing.T) {
	for _, base := range []string{issuer, standardIssuer} {
		t.Run(base, func(t *testing.T) {
			s := newExchange()
			handler := routes(s)
			owner := strings.Repeat("a", 64)
			s.syncStation(teacherChannel(owner), "POST", heartbeat{Protocol: 1, Tab: randomCommandID(), Window: randomCommandID(), Source: "screen", Sharing: true, settings: settings{Task: "pulse", BPM: 65}}, assignment{})
			other := issuer
			if base == issuer {
				other = standardIssuer
			}
			send := func(method, path, bearer, body string, want int) *httptest.ResponseRecorder {
				t.Helper()
				r := httptest.NewRequest(method, path, strings.NewReader(body))
				r.Header.Set("X-Forwarded-Host", "untrusted.example")
				r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
				if r.URL.Path == "/oauth/authorize" {
					r.Header.Set("Origin", "https://"+r.Host)
				}
				if r.URL.Path == "/teacher/mcp" {
					r.Header.Set("Content-Type", "application/json")
					r.Header.Set("Accept", "application/json, text/event-stream")
				}
				if bearer != "" {
					r.Header.Set("Authorization", "Bearer "+bearer)
				}
				w := httptest.NewRecorder()
				handler.ServeHTTP(w, r)
				if w.Code != want {
					t.Fatalf("%s %s got %d want %d", method, r.URL.Path, w.Code, want)
				}
				return w
			}
			obj := func(w *httptest.ResponseRecorder) fields {
				var data fields
				if json.Unmarshal(w.Body.Bytes(), &data) != nil {
					t.Fatal("invalid JSON")
				}
				return data
			}
			metadata := obj(send("GET", base+"/.well-known/oauth-authorization-server", "", "", 200))
			if metadata["issuer"] != base || metadata["authorization_endpoint"] != issuer+"/oauth/authorize" || metadata["token_endpoint"] != base+"/oauth/token" {
				t.Fatal("inconsistent issuer metadata")
			}
			if (metadata["registration_endpoint"] != nil) != (base == issuer) {
				t.Fatal("registration")
			}
			info := obj(send("GET", base+discovery, "", "", 200))
			if info["resource"] != base+"/teacher/mcp" || info["authorization_servers"].([]any)[0] != base {
				t.Fatal("audience")
			}
			if !strings.Contains(send("POST", base+"/teacher/mcp", "", "{}", 401).Header().Get("WWW-Authenticate"), base+discovery) {
				t.Fatal("challenge")
			}
			pair := obj(send("POST", issuer+"/api/teacher-access", owner, `{"action":"pair","scope":"lesson.read"}`, 201))["pair"].(string)
			v := randomID()
			p := url.Values{"client_id": {clientID}, "response_type": {"code"}, "resource": {base + "/teacher/mcp"}, "scope": {readScope}, "redirect_uri": {redirect}, "state": {"state"}, "code_challenge": {challenge(v)}, "code_challenge_method": {"S256"}}
			send("GET", issuer+"/oauth/authorize?"+p.Encode(), "", "", 200)
			p.Set("pair", pair)
			p.Set("accept", "yes")
			p.Add("resource", other+"/teacher/mcp")
			send("POST", issuer+"/oauth/authorize", "", p.Encode(), 400)
			p.Set("resource", base+"/teacher/mcp")
			w := send("POST", issuer+"/oauth/authorize", "", p.Encode(), 303)
			u, err := url.Parse(w.Header().Get("Location"))
			if err != nil || u.Query().Get("iss") != base {
				t.Fatal("bad callback issuer")
			}
			f := url.Values{"client_id": {clientID}, "grant_type": {"authorization_code"}, "code": {u.Query().Get("code")}, "code_verifier": {v}, "redirect_uri": {redirect}, "resource": {other + "/teacher/mcp"}}
			send("POST", other+"/oauth/token", "", f.Encode(), 400)
			f.Set("resource", base+"/teacher/mcp")
			token := obj(send("POST", base+"/oauth/token", "", f.Encode(), 200))
			for i := 0; i < 2; i++ {
				access := token["access_token"].(string)
				send("POST", other+"/teacher/mcp", access, "{}", 401)
				data := obj(send("POST", base+"/teacher/mcp", access, `{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}`, 200))
				if data["result"] == nil {
					t.Fatal("MCP unavailable")
				}
				if i == 0 {
					refresh := url.Values{"client_id": {clientID}, "grant_type": {"refresh_token"}, "refresh_token": {token["refresh_token"].(string)}, "resource": {other + "/teacher/mcp"}}
					send("POST", other+"/oauth/token", "", refresh.Encode(), 400)
					refresh.Set("resource", base+"/teacher/mcp")
					token = obj(send("POST", base+"/oauth/token", "", refresh.Encode(), 200))
				}
			}
			for _, path := range []string{"/oauth/authorize", "/oauth/register", "/api/teacher-access", "/teacher/mcp?bad=1", "/oauth/token?bad=1"} {
				send("POST", standardIssuer+path, "", "", 404)
			}
		})
	}
}
