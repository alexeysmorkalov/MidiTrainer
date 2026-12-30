package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"html/template"
	"io"
	"maps"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"

	"golang.org/x/time/rate"
)

const (
	standardHost     = "midi.xxxxxxxl.ru"
	standardIssuer   = "https://" + standardHost
	standardResource = standardIssuer + "/teacher/mcp"
	teacherHost      = standardHost + ":8443"
	issuer           = "https://" + teacherHost
	resource         = issuer + "/teacher/mcp"
	discovery        = "/.well-known/oauth-protected-resource/teacher/mcp"
	redirect         = "https://chatgpt.com/connector_platform_oauth_redirect"
	pluginRedirect   = "https://chatgpt.com/connector/oauth/ZGLgkkUgQ4fv"
	clientID         = "miditrainer-chatgpt"
	readScope        = "lesson.read"
	controlScope     = "lesson.control"
	bothScopes       = readScope + " " + controlScope
)

// Only exact authorities are trusted. Never derive an issuer from forwarding headers.
func teacherIssuer(host string) string {
	switch host {
	case standardHost:
		return standardIssuer
	case teacherHost:
		return issuer
	default:
		return ""
	}
}

func teacherRoute443(r *http.Request) bool {
	if r.URL.RawQuery != "" || r.URL.ForceQuery || r.URL.RawPath != "" {
		return false
	}
	switch r.URL.Path {
	case discovery, "/.well-known/oauth-protected-resource", "/.well-known/oauth-authorization-server":
		return r.Method == "GET"
	case "/oauth/token", "/teacher/mcp":
		return r.Method == "POST"
	}
	return false
}

// Only teacherAuth's lock protects progress. No request values are recorded.
type progress struct {
	trace   ownerTrace
	stage   string
	expires time.Time
}
type grant struct {
	Voice      bool
	Audience   string
	DebugDay   bool
	progress   *progress
	History    *sessionHistory
	Key        [32]byte
	Tab, Scope string
	Until      time.Time
}
type ticket struct {
	Retry bool
	grant
	Kind, Challenge, Redirect string
	Expiry                    time.Time
}
type teacherAuth struct {
	sync.Mutex
	latest  map[[32]byte]*progress
	entries map[[32]byte]ticket
	now     func() time.Time
}
type identity struct{}
type fields = map[string]any

func randomID() string {
	var b [32]byte
	rand.Read(b[:])
	return base64.RawURLEncoding.EncodeToString(b[:])
}
func digest(v string) [32]byte  { return sha256.Sum256([]byte(v)) }
func challenge(v string) string { d := digest(v); return base64.RawURLEncoding.EncodeToString(d[:]) }
func (a *teacherAuth) issue(t ticket, ttl time.Duration) string {
	raw := randomID()
	t.Expiry = a.now().Add(ttl)
	a.entries[digest(raw)] = t
	return raw
}
func (a *teacherAuth) lookup(raw, kind string) (ticket, bool) {
	t, ok := a.entries[digest(raw)]
	return t, ok && t.Kind == kind && a.now().Before(t.Expiry) && a.now().Before(t.Until)
}
func respond(w http.ResponseWriter, code int, data fields) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(data)
}
func invalid(w http.ResponseWriter) { respond(w, 400, fields{"error": "invalid_request"}) }
func scopeOf(raw string) string {
	if raw == readScope {
		return readScope
	}
	if raw == bothScopes || raw == controlScope+" "+readScope {
		return bothScopes
	}
	return ""
}

// The proxy sets no-referrer. For a form POST Chromium would then send
// Origin: null. Keep the consent URL query private but send the exact origin.
var consent = template.Must(template.New("consent").Parse(`<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="referrer" content="strict-origin"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MidiTrainer · доступ</title>
<h1>Подключить ChatGPT к уроку?</h1>
<p>ChatGPT сможет читать состояние урока и получать результаты дистанционных попыток.{{if .Control}} Также сможет назначать задания, включать образец, запускать и останавливать упражнение.{{end}}</p>
<p>Доступ до 12 часов с выдачи кода, для отладочного кода до 24 часов с подключения или до перезапуска сервера. Для отмены закройте страницу.</p>
<form method="post" action="/oauth/authorize">{{range $k,$v := .Params}}<input type="hidden" name="{{$k}}" value="{{$v}}">{{end}}
<label>Код привязки владельца урока <input name="pair" type="password" required autocomplete="off"></label>
<p>Вводите код только на этой странице. Не отправляйте его в чат.</p><button name="accept" value="yes">Разрешить доступ</button></form></html>`))
var challengeRE = regexp.MustCompile("^[A-Za-z0-9_-]{43}$")
var verifierRE = regexp.MustCompile("^[A-Za-z0-9._~-]{43,128}$")

func allowedRedirect(uri string) bool { return uri == redirect || uri == pluginRedirect }

func (a *teacherAuth) authorize(w http.ResponseWriter, r *http.Request) {
	p := r.URL.Query()
	if r.Method == "POST" {
		if r.Header.Get("Origin") != issuer {
			reason(r, "consent_origin")
			w.WriteHeader(http.StatusForbidden)
			return
		}
		if r.ParseForm() != nil {
			reason(r, "invalid_form")
			invalid(w)
			return
		}
		p = r.PostForm
	}
	var t ticket
	var ok bool
	raw := strings.TrimSpace(p.Get("pair"))
	if r.Method == "POST" {
		t, ok = a.lookup(raw, "pair")
		if ok {
			t.progress.event("consent_received")
		}
	}
	audience := p.Get("resource")
	callbackIssuer := issuer
	if audience == standardResource {
		callbackIssuer = standardIssuer
	}
	scope := scopeOf(p.Get("scope"))
	if p.Get("response_type") != "code" || p.Get("client_id") != clientID || !allowedRedirect(p.Get("redirect_uri")) ||
		len(p["resource"]) != 1 || (audience != resource && audience != standardResource) || scope == "" || p.Get("code_challenge_method") != "S256" ||
		!challengeRE.MatchString(p.Get("code_challenge")) || len(p.Get("state")) > 2048 {
		reason(r, "invalid_parameters")
		if ok {
			t.progress.event("invalid_parameters")
		}
		invalid(w)
		return
	}
	if r.Method == "GET" {
		params := map[string]string{}
		for _, k := range []string{"client_id", "redirect_uri", "code_challenge_method", "code_challenge", "resource", "response_type", "scope", "state"} {
			params[k] = p.Get(k)
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; base-uri 'none'")
		consent.Execute(w, fields{"Control": scope == bothScopes, "Params": params})
		return
	}
	if !ok {
		reason(r, "invalid_pair")
		respond(w, 400, fields{"error": "invalid_request", "error_description": "Код неверен, уже использован или истёк. Начните подключение заново в ChatGPT с новым кодом."})
		return
	}
	if p.Get("accept") != "yes" || (scope == bothScopes && t.Scope != bothScopes) {
		reason(r, "consent_denied")
		t.progress.event("consent_denied")
		invalid(w)
		return
	}
	if t.Retry {
		// Keep just the newest PKCE-bound exchange for this pairing.
		maps.DeleteFunc(a.entries, func(_ [32]byte, old ticket) bool { return old.Kind == "code" && old.progress == t.progress })
	} else {
		delete(a.entries, digest(raw))
	}
	t.progress.mark("redirect_issued")
	reason(r, "redirect_issued")
	t.Scope = scope
	t.Audience = audience
	code := a.issue(ticket{grant: t.grant, Kind: "code", Redirect: p.Get("redirect_uri"), Challenge: p.Get("code_challenge")}, min(time.Minute, t.Expiry.Sub(a.now())))
	q := url.Values{"code": {code}, "iss": {callbackIssuer}, "state": {p.Get("state")}}
	w.Header().Set("Location", p.Get("redirect_uri")+"?"+q.Encode())
	w.WriteHeader(303)
}

func (a *teacherAuth) token(w http.ResponseWriter, r *http.Request) {
	if r.ParseForm() != nil {
		reason(r, "invalid_form")
		invalid(w)
		return
	}
	p := r.PostForm
	expected := teacherIssuer(r.Host) + "/teacher/mcp"
	reason(r, "unmatched_code")
	if p.Get("grant_type") == "refresh_token" {
		reason(r, "unmatched_refresh")
		if t, ok := a.lookup(p.Get("refresh_token"), "refresh"); ok {
			t.progress.event("refresh_received")
			reason(r, "refresh_rejected")
		}
	}
	if t, ok := a.lookup(p.Get("code"), "code"); ok {
		t.progress.event("token_received")
		switch {
		case p.Get("client_id") != clientID:
			t.progress.mark("token_client")
			reason(r, "token_client")
		case len(p["resource"]) != 1 || p.Get("resource") != expected || t.Audience != expected:
			t.progress.mark("token_resource")
			reason(r, "token_resource")
		case p.Get("grant_type") != "authorization_code":
			t.progress.mark("token_grant_type")
			reason(r, "token_grant_type")
		case p.Get("redirect_uri") != t.Redirect:
			t.progress.mark("token_redirect")
			reason(r, "token_redirect")
		case !verifierRE.MatchString(p.Get("code_verifier")) || challenge(p.Get("code_verifier")) != t.Challenge:
			t.progress.mark("token_pkce")
			reason(r, "token_pkce")
		case p.Get("scope") != "" && scopeOf(p.Get("scope")) != t.Scope:
			t.progress.mark("token_scope")
			reason(r, "token_scope")
		}
	}
	if p.Get("client_id") != clientID || len(p["resource"]) != 1 || p.Get("resource") != expected {
		invalid(w)
		return
	}
	raw := p.Get("code")
	kind := "code"
	switch p.Get("grant_type") {
	case "authorization_code":
		if !allowedRedirect(p.Get("redirect_uri")) || !verifierRE.MatchString(p.Get("code_verifier")) {
			invalid(w)
			return
		}
	case "refresh_token":
		raw = p.Get("refresh_token")
		kind = "refresh"
	default:
		invalid(w)
		return
	}
	t, ok := a.lookup(raw, kind)
	if !ok || t.Audience != expected || (kind == "code" && (p.Get("redirect_uri") != t.Redirect || challenge(p.Get("code_verifier")) != t.Challenge)) ||
		(p.Get("scope") != "" && scopeOf(p.Get("scope")) != t.Scope) {
		respond(w, 400, fields{"error": "invalid_grant"})
		return
	}
	delete(a.entries, digest(raw))
	ttl := min(15*time.Minute, t.Until.Sub(a.now()))
	if t.DebugDay {
		now := a.now()
		if kind == "code" {
			t.Until = now.Add(24 * time.Hour)
		}
		ttl = t.Until.Sub(now)
	}
	if kind == "refresh" {
		t.progress.event("refresh_issued")
		reason(r, "refresh_issued")
		maps.DeleteFunc(a.entries, func(_ [32]byte, other ticket) bool { return other.Kind == "access" && other.History == t.History })
	}
	if kind == "code" {
		maps.DeleteFunc(a.entries, func(_ [32]byte, old ticket) bool { return old.Kind == "pair" && old.progress == t.progress })
		t.progress.expires = t.Until
		t.progress.mark("token_issued")
		reason(r, "token_issued")
	}
	access := a.issue(ticket{grant: t.grant, Kind: "access"}, ttl)
	refresh := a.issue(ticket{grant: t.grant, Kind: "refresh"}, t.Until.Sub(a.now()))
	respond(w, 200, fields{"access_token": access, "token_type": "Bearer", "expires_in": int(ttl.Seconds()), "refresh_token": refresh, "scope": t.Scope})
}

func registerTeacher(mux *http.ServeMux, s *exchange) {
	a := &teacherAuth{latest: make(map[[32]byte]*progress), entries: make(map[[32]byte]ticket), now: s.now}
	limiter := rate.NewLimiter(15, 50)
	guard := func(pattern string, fn http.HandlerFunc) {
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Cache-Control", "no-store")
			w.Header().Set("Referrer-Policy", "no-referrer")
			origin := r.Header.Get("Origin")
			base := teacherIssuer(r.Host)
			if base == "" || (origin != "" && origin != base && origin != "https://chatgpt.com") {
				reason(r, "host_or_origin")
				w.WriteHeader(403)
				return
			}
			if base == standardIssuer && !teacherRoute443(r) {
				reason(r, "route_not_exposed")
				w.WriteHeader(404)
				return
			}
			if !limiter.Allow() {
				reason(r, "rate_limit")
				w.WriteHeader(429)
				return
			}
			limit := int64(32 << 10)
			if r.URL.Path == "/teacher/mcp" {
				limit = lessonBodyLimit
			}
			r.Body = http.MaxBytesReader(w, r.Body, limit)
			fn(w, r)
		})
	}
	locked := func(fn http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			// Do not wait for a slow client body while holding the grant lock.
			if r.Method == "POST" {
				data, e := io.ReadAll(r.Body)
				if e != nil {
					reason(r, "body_read")
					invalid(w)
					return
				}
				r.Body = io.NopCloser(bytes.NewReader(data))
			}
			a.Lock()
			defer a.Unlock()
			maps.DeleteFunc(a.entries, func(_ [32]byte, t ticket) bool { return !a.now().Before(t.Expiry) || !a.now().Before(t.Until) })
			fn(w, r)
		}
	}
	scopes := []string{readScope, controlScope}
	for _, path := range []string{discovery, "/.well-known/oauth-protected-resource"} {
		guard("GET "+path, func(w http.ResponseWriter, r *http.Request) {
			base := teacherIssuer(r.Host)
			respond(w, 200, fields{"resource": base + "/teacher/mcp", "authorization_servers": []string{base}, "scopes_supported": scopes, "bearer_methods_supported": []string{"header"}})
		})
	}
	guard("GET /.well-known/oauth-authorization-server", func(w http.ResponseWriter, r *http.Request) {
		base := teacherIssuer(r.Host)
		meta := fields{"issuer": base, "authorization_endpoint": issuer + "/oauth/authorize", "token_endpoint": base + "/oauth/token",
			"authorization_response_iss_parameter_supported": true,
			"response_types_supported":                       []string{"code"}, "grant_types_supported": []string{"authorization_code", "refresh_token"},
			"token_endpoint_auth_methods_supported": []string{"none"}, "code_challenge_methods_supported": []string{"S256"}, "scopes_supported": scopes}
		if base == issuer {
			meta["registration_endpoint"] = issuer + "/oauth/register"
		}
		respond(w, 200, meta)
	})
	// One public ChatGPT client. No arbitrary redirect URLs or remote metadata fetches.
	guard("POST /oauth/register", func(w http.ResponseWriter, r *http.Request) {
		var in struct {
			Redirects []string `json:"redirect_uris"`
			Auth      string   `json:"token_endpoint_auth_method"`
		}
		if json.NewDecoder(r.Body).Decode(&in) != nil || len(in.Redirects) != 1 || in.Redirects[0] != redirect || (in.Auth != "" && in.Auth != "none") {
			invalid(w)
			return
		}
		respond(w, 201, fields{"client_id": clientID, "redirect_uris": in.Redirects, "token_endpoint_auth_method": "none", "grant_types": []string{"authorization_code", "refresh_token"}, "response_types": []string{"code"}})
	})
	guard("GET /oauth/authorize", locked(a.authorize))
	guard("POST /oauth/authorize", locked(a.authorize))
	guard("POST /oauth/token", locked(a.token))
	guard("POST /api/teacher-access", locked(func(w http.ResponseWriter, r *http.Request) {
		raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		if !ok || !tokenPattern.MatchString(raw) {
			w.WriteHeader(401)
			return
		}
		key := teacherChannel(raw)
		var req struct {
			Action, Scope string
			Retry         bool
			DebugDay      bool `json:"debug_day"`
		}
		if json.NewDecoder(r.Body).Decode(&req) != nil {
			invalid(w)
			return
		}
		maps.DeleteFunc(a.latest, func(_ [32]byte, p *progress) bool { return !a.now().Before(p.expires) })
		if req.Action == "trace" {
			events := []traceEvent{}
			if p := a.latest[key]; p != nil {
				events = p.snapshot()
			}
			respond(w, 200, fields{"events": events, "revision": revision})
			return
		}
		if req.Action == "status" {
			stage := "unknown"
			if p := a.latest[key]; p != nil {
				stage = p.stage
			}
			respond(w, 200, fields{"stage": stage})
			return
		}
		if req.Action == "revoke" {
			reason(r, "revoked")
			delete(a.latest, key)
			maps.DeleteFunc(a.entries, func(_ [32]byte, t ticket) bool { return t.Key == key })
			w.WriteHeader(204)
			return
		}
		scope := scopeOf(req.Scope)
		if req.Action != "pair" || scope == "" {
			invalid(w)
			return
		}
		s.Lock()
		st := s.stations[key]
		var tab string
		if st != nil && s.now().Sub(st.Seen) < onlineWindow && st.Device.Protocol == 1 {
			tab = st.Device.Tab
		}
		s.Unlock()
		if tab == "" {
			w.WriteHeader(409)
			return
		}
		maps.DeleteFunc(a.entries, func(_ [32]byte, t ticket) bool { return t.Key == key && (t.Kind == "pair" || t.Kind == "code") })
		if len(a.entries) >= 512 || (len(a.latest) >= 512 && a.latest[key] == nil) {
			w.WriteHeader(429)
			return
		}
		pairTTL, grantTTL, progressTTL := 10*time.Minute, 12*time.Hour, 15*time.Minute
		if req.DebugDay {
			pairTTL, grantTTL, progressTTL = 24*time.Hour, 24*time.Hour, 24*time.Hour
		}
		p := &progress{stage: "pair_issued", expires: a.now().Add(progressTTL)}
		p.event("pair_issued")
		reason(r, "pair_issued")
		a.latest[key] = p
		raw = a.issue(ticket{grant: grant{DebugDay: req.DebugDay, progress: p, History: &sessionHistory{issued: make(map[string]assignment), input: make(map[string][32]byte)}, Key: key, Tab: tab, Scope: scope, Until: a.now().Add(grantTTL)}, Kind: "pair", Retry: req.Retry}, pairTTL)
		respond(w, 201, fields{"pair": raw, "expires_in": int(pairTTL.Seconds())})
	}))
	transport := teacherTransport(s)
	guard("/teacher/mcp", func(w http.ResponseWriter, r *http.Request) {
		raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		a.Lock()
		t, valid := a.lookup(raw, "access")
		valid = valid && t.Audience == teacherIssuer(r.Host)+"/teacher/mcp"
		if ok && valid {
			t.progress.mark("mcp_received")
			reason(r, "mcp_received")
		}
		a.Unlock()
		if !ok || !valid {
			reason(r, "missing_or_invalid_bearer")
			w.Header().Set("WWW-Authenticate", `Bearer resource_metadata="`+teacherIssuer(r.Host)+discovery+`", scope="`+bothScopes+`"`)
			w.WriteHeader(401)
			return
		}
		transport.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), identity{}, t.grant)))
	})
}
