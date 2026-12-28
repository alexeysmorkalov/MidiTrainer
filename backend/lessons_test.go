package main

import (
	"crypto/sha256"
	"fmt"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestLessonAccess(t *testing.T) {
	s := newExchange()
	now := time.Now()
	s.now = func() time.Time { return now }
	handler := routes(s)
	reader := strings.Repeat("a", 64)
	writer := fmt.Sprintf("%x", sha256.Sum256([]byte(reader)))
	data := `{"id":"0123456789abcdef0123456789abcdef","bpm":75,"task":"transition","offsetsMs":[0,1,2,null,0,20,1,-1,0,1,2,3],"extra":1,"wrong":1}`
	request := func(method, key, body string, status int) string {
		t.Helper()
		r := httptest.NewRequest(method, "/api/lessons", strings.NewReader(body))
		r.Header.Set("Authorization", "Bearer "+key)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != status || w.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("status %d expected %d", w.Code, status)
		}
		return strings.TrimSpace(w.Body.String())
	}
	request("GET", "", "", 401)
	request("POST", writer, strings.Replace(data, "75", "0", 1), 400)
	request("POST", writer, strings.Replace(data, "null,", "", 1), 400)
	request("POST", writer, data, 201)
	request("POST", writer, data, 204)
	if request("GET", writer, "", 200) != "[]" || request("GET", strings.Repeat("b", 64), "", 200) != "[]" {
		t.Fatal("unrelated key read a lesson")
	}
	if strings.Count(request("GET", reader, "", 200), "transition") != 1 {
		t.Fatal("expected one attempt")
	}
	now = now.Add(lifetime)
	if request("GET", reader, "", 200) != "[]" {
		t.Fatal("expired lesson")
	}
}
