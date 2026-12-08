package client

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"os"
	"reflect"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

const contractPath = "../../../eds-api/src/main/resources/openapi.json"

// The contract is the source of truth: every operation the client uses must
// exist in it with the same schemas, and every field the Go types read or
// send must be a property of the schema.
func TestClientMatchesContract(t *testing.T) {
	data, err := os.ReadFile(contractPath)
	if err != nil {
		t.Fatalf("the contract is needed for this test: %v", err)
	}
	var doc struct {
		Paths      map[string]map[string]json.RawMessage `json:"paths"`
		Components struct {
			Schemas map[string]json.RawMessage `json:"schemas"`
		} `json:"components"`
	}
	if err := json.Unmarshal(data, &doc); err != nil {
		t.Fatal(err)
	}
	props := func(name string) map[string]bool {
		out := map[string]bool{}
		var walk func(raw json.RawMessage)
		walk = func(raw json.RawMessage) {
			var s struct {
				Ref        string                     `json:"$ref"`
				AllOf      []json.RawMessage          `json:"allOf"`
				Properties map[string]json.RawMessage `json:"properties"`
			}
			if json.Unmarshal(raw, &s) != nil {
				return
			}
			if s.Ref != "" {
				walk(doc.Components.Schemas[s.Ref[strings.LastIndex(s.Ref, "/")+1:]])
			}
			for _, a := range s.AllOf {
				walk(a)
			}
			for p := range s.Properties {
				out[p] = true
			}
		}
		walk(doc.Components.Schemas[name])
		return out
	}
	// Every registered type, nested ones included, only has the contract's
	// fields.
	for schema, goType := range Types {
		known := props(schema)
		if len(known) == 0 {
			t.Errorf("schema %s has no properties in the contract", schema)
		}
		for _, field := range jsonFields(reflect.TypeOf(goType)) {
			if !known[field] {
				t.Errorf("%s: field %q is not in the contract", schema, field)
			}
		}
	}
	if len(Operations) < 25 {
		t.Errorf("only %d operations are checked", len(Operations))
	}
	for _, op := range Operations {
		raw, ok := doc.Paths[op.Path][strings.ToLower(op.Method)]
		if !ok {
			t.Errorf("%s %s is not in the contract", op.Method, op.Path)
			continue
		}
		text := string(raw)
		for _, schema := range []string{op.Request, op.Response} {
			if schema == "" {
				continue
			}
			if !strings.Contains(text, "#/components/schemas/"+schema+`"`) {
				t.Errorf("%s %s doesn't use schema %s in the contract", op.Method, op.Path, schema)
			}
			goType, ok := Types[schema]
			if !ok {
				t.Errorf("no Go type registered for schema %s", schema)
				continue
			}
			known := props(schema)
			if len(known) == 0 {
				t.Errorf("schema %s has no properties in the contract", schema)
			}
			for _, field := range jsonFields(reflect.TypeOf(goType)) {
				if !known[field] {
					t.Errorf("%s: field %q is not in the contract", schema, field)
				}
			}
		}
	}
}

func jsonFields(t reflect.Type) []string {
	var out []string
	for i := 0; i < t.NumField(); i++ {
		f := t.Field(i)
		if f.Anonymous {
			out = append(out, jsonFields(f.Type)...)
			continue
		}
		name := strings.Split(f.Tag.Get("json"), ",")[0]
		if name != "" && name != "-" {
			out = append(out, name)
		}
	}
	return out
}

func TestLoginVersionLogout(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var in ProcessMemberRequest
		_ = json.NewDecoder(r.Body).Decode(&in)
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/api/v1/version":
			w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","version":"2.0-SNAPSHOT","database":"H2","persistent":false}`))
		case "/api/v1/members/login":
			if in.AccountName != "kim" || in.CredentialType != "PASSPHRASE" || in.Credential != "c2VjcmV0" {
				w.Write([]byte(`{"returnCode":401,"returnMessage":"Cannot authenticate."}`))
				return
			}
			w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","memberId":"m1","session":"dG9rZW4="}`))
		case "/api/v1/members/logout":
			if in.CredentialType != "SESSION" || in.Credential != "dG9rZW4=" {
				w.Write([]byte(`{"returnCode":401,"returnMessage":"Cannot authenticate."}`))
				return
			}
			w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok"}`))
		default:
			w.WriteHeader(404)
			w.Write([]byte(`<html>not found</html>`))
		}
	}))
	defer srv.Close()
	ctx := context.Background()
	c := New(srv.URL + "/api/v1/")

	v, err := c.Version(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if v.Version != "2.0-SNAPSHOT" || v.Database != "H2" || v.Persistent == nil || *v.Persistent {
		t.Errorf("version: %+v", v)
	}
	token, err := c.Login(ctx, "kim", "secret")
	if err != nil || token != "dG9rZW4=" {
		t.Fatalf("login: %q, %v", token, err)
	}
	if err := c.Logout(ctx, token); err != nil {
		t.Errorf("logout: %v", err)
	}

	_, err = c.Login(ctx, "kim", "wrong")
	var e *exit.Error
	if !errors.As(err, &e) || e.Code != exit.Auth || e.ReturnCode != 401 {
		t.Errorf("wrong passphrase: %+v", err)
	}
	_, err = New(srv.URL + "/wrong").Version(ctx)
	if !errors.As(err, &e) || e.Code != exit.NotFound {
		t.Errorf("wrong URL: %+v", err)
	}
	srv.Close()
	_, err = c.Version(ctx)
	if !errors.As(err, &e) || e.Code != exit.Network {
		t.Errorf("stone down: %+v", err)
	}
}

func TestLoginCarriesTheClaimCodeOnlyWhenAskedTo(t *testing.T) {
	var seen []string
	var recovery []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var in ProcessMemberRequest
		_ = json.NewDecoder(r.Body).Decode(&in)
		seen = append(seen, in.ClaimCode)
		w.Header().Set("Content-Type", "application/json")
		if in.ClaimCode != "" {
			w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","memberId":"m1","session":"dG9rZW4=","recoveryKey":"Y29kZQ=="}`))
			return
		}
		w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","memberId":"m1","session":"dG9rZW4="}`))
	}))
	defer srv.Close()
	ctx := context.Background()

	// The environment is not the client's business: a code exported for
	// one stone never goes with the logins to any other.
	t.Setenv("EDS_CLAIM_CODE", "  from-the-environment  ")
	if _, err := New(srv.URL+"/api/v1").Login(ctx, "kim", "secret"); err != nil {
		t.Fatal(err)
	}
	for _, code := range []string{" from-the-flag ", "  "} {
		answer, err := New(srv.URL+"/api/v1").WithClaimCode(code).LoginAnswer(ctx, "kim", "secret")
		if err != nil {
			t.Fatal(err)
		}
		recovery = append(recovery, answer.RecoveryKey)
	}
	want := []string{"", "from-the-flag", ""}
	if strings.Join(seen, "|") != strings.Join(want, "|") {
		t.Errorf("claim codes sent %q, want %q", seen, want)
	}
	if strings.Join(recovery, "|") != "Y29kZQ==|" {
		t.Errorf("recovery codes of the answers %q", recovery)
	}
}

// What a stone answers is made safe for a terminal where it enters, and plain
// http to another computer is refused before a request is made.
func TestAnswersAreMadeSafeAndPlainHTTPIsRefused(t *testing.T) {
	t.Setenv("TOLK_ALLOW_HTTP", "")
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"returnCode":404,"returnMessage":"no \u001b]8;;http://evil.example\u0007link\u001b]8;;\u0007 \u001b[31mred"}`))
	}))
	defer srv.Close()
	err := New(srv.URL).Logout(context.Background(), "token")
	var e *exit.Error
	if !errors.As(err, &e) || e.Message != "no link red" || e.ReturnMessage != "no link red" {
		t.Errorf("the error is %+v", err)
	}
	for _, base := range []string{"http://203.0.113.9/api/v1", "http://stone.example.com:8080/api/v1"} {
		_, err := New(base).Version(context.Background())
		if err == nil || !strings.Contains(err.Error(), "plain http") {
			t.Errorf("%s: %v", base, err)
		}
		if _, err := New(base).Upload(context.Background(), "t", "d", strings.NewReader("x"), 1); err == nil || !strings.Contains(err.Error(), "plain http") {
			t.Errorf("upload to %s: %v", base, err)
		}
		if _, err := New(base).Download(context.Background(), "t", "d", 0, ""); err == nil || !strings.Contains(err.Error(), "plain http") {
			t.Errorf("download from %s: %v", base, err)
		}
	}
	// A redirect from https to plain http isn't followed.
	plain := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		t.Error("the redirect was followed")
	}))
	defer plain.Close()
	secure := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, plain.URL, http.StatusTemporaryRedirect)
	}))
	defer secure.Close()
	c := New(secure.URL)
	c.HTTP = secure.Client()
	c.HTTP.CheckRedirect = New("").HTTP.CheckRedirect
	if _, err := c.Version(context.Background()); err == nil || !strings.Contains(err.Error(), "plain http") {
		t.Errorf("a redirect to plain http: %v", err)
	}
}

// A stone is reached with TLS 1.3 and the groups of the stone (stonetls), by
// the client of the JSON operations and by the one of the content alike.
func TestClientsSpeakTheStoneTLSSettings(t *testing.T) {
	reach := func(t *testing.T, server *httptest.Server, pick func(*Client) *http.Client) error {
		t.Helper()
		c := New(server.URL)
		client := pick(c)
		transport, ok := client.Transport.(*http.Transport)
		if !ok {
			t.Fatalf("the client has no transport of its own: %T", client.Transport)
		}
		if transport.Proxy == nil || !transport.ForceAttemptHTTP2 {
			t.Error("the transport lost the proxy of the environment or HTTP/2")
		}
		if transport.TLSClientConfig.MinVersion != tls.VersionTLS13 {
			t.Errorf("MinVersion = %#x, want TLS 1.3", transport.TLSClientConfig.MinVersion)
		}
		roots := x509.NewCertPool()
		roots.AddCert(server.Certificate())
		transport.TLSClientConfig.RootCAs = roots
		response, err := client.Get(server.URL)
		if err == nil {
			_ = response.Body.Close()
		}
		return err
	}
	serve := func(config *tls.Config) *httptest.Server {
		server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { _, _ = w.Write([]byte("ok")) }))
		server.TLS = config
		server.Config.ErrorLog = log.New(io.Discard, "", 0)
		server.StartTLS()
		t.Cleanup(server.Close)
		return server
	}
	for name, pick := range map[string]func(*Client) *http.Client{"JSON": func(c *Client) *http.Client { return c.HTTP }, "content": func(c *Client) *http.Client { return c.Content }} {
		if err := reach(t, serve(&tls.Config{MinVersion: tls.VersionTLS13, CurvePreferences: []tls.CurveID{tls.CurveP384}}), pick); err != nil {
			t.Errorf("%s: a TLS 1.3 server with P-384: %v", name, err)
		}
		if err := reach(t, serve(&tls.Config{MaxVersion: tls.VersionTLS12}), pick); err == nil {
			t.Errorf("%s: a TLS 1.2 server was reached", name)
		}
		if err := reach(t, serve(&tls.Config{MinVersion: tls.VersionTLS13, CurvePreferences: []tls.CurveID{tls.X25519}}), pick); err == nil {
			t.Errorf("%s: a server with X25519 only was reached", name)
		}
	}
}

// The acts which last carry the account and its passphrase in a JSON operation, and no session: the stone refuses a session for
// them, and the resource forms of five of them are not in the contract any more.
func TestActsWhichLastCarryThePassphrase(t *testing.T) {
	type seen struct {
		method, path, authorization string
		body                        map[string]any
	}
	var got []seen
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		_ = json.NewDecoder(r.Body).Decode(&body)
		got = append(got, seen{r.Method, strings.TrimPrefix(r.URL.Path, "/api/v1"), r.Header.Get("Authorization"), body})
		w.Header().Set("Content-Type", "application/json")
		w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","memberId":"m1","invitation":"tok","settings":{}}`))
	}))
	defer srv.Close()
	c := New(srv.URL + "/api/v1")
	ctx := context.Background()
	proof := Proof{Account: "kim", Passphrase: "secret"}

	if id, err := c.CreateMember(ctx, proof, "olaf", "made", RoleStandard); err != nil || id != "m1" {
		t.Fatalf("CreateMember: %q %v", id, err)
	}
	for name, err := range map[string]error{
		"SetRole":      c.SetRole(ctx, proof, "m1", RoleAdmin),
		"DeleteMember": c.DeleteMember(ctx, proof, "m1"),
		"AddTrustee":   c.AddTrustee(ctx, proof, "c1", "m1", TrustRead),
		"AlterTrustee": c.AlterTrustee(ctx, proof, "c1", "m1", TrustWrite),
	} {
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
	}
	if token, err := c.Invite(ctx, proof, "åse", "c1", TrustRead); err != nil || token != "tok" {
		t.Fatalf("Invite: %q %v", token, err)
	}
	if _, err := c.ChangeSettings(ctx, proof, map[string]string{"eds.system.locale": "DA"}); err != nil {
		t.Fatalf("ChangeSettings: %v", err)
	}

	paths := map[string]bool{}
	for _, one := range got {
		paths[one.method+" "+one.path] = true
		if one.authorization != "" {
			t.Errorf("%s %s sent a session: %q", one.method, one.path, one.authorization)
		}
		if one.body["accountName"] != "kim" || one.body["credentialType"] != "PASSPHRASE" || one.body["credential"] != "c2VjcmV0" {
			t.Errorf("%s %s: the proof is %v %v %v", one.method, one.path, one.body["accountName"], one.body["credentialType"], one.body["credential"])
		}
	}
	for _, want := range []string{"POST /members/createMember", "POST /members/alterMember", "POST /members/deleteMember", "POST /members/inviteMember",
		"POST /trustees/addTrustee", "POST /trustees/alterTrustee", "POST /settings"} {
		if !paths[want] {
			t.Errorf("%s was not called; called: %v", want, paths)
		}
	}
	if len(got) != 7 {
		t.Errorf("%d requests, want 7", len(got))
	}
	// What was added: the creator's passphrase is not the new account's.
	if got[0].body["newCredential"] != "bWFkZQ==" || got[0].body["credential"] == got[0].body["newCredential"] {
		t.Errorf("the new account's passphrase is %v, the creator's %v", got[0].body["newCredential"], got[0].body["credential"])
	}
}

// Reading the settings is a session's; the plain read carries no change.
func TestReadingTheSettingsCarriesTheSession(t *testing.T) {
	var body map[string]any
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = json.NewDecoder(r.Body).Decode(&body)
		w.Write([]byte(`{"returnCode":200,"returnMessage":"Ok","settings":{}}`))
	}))
	defer srv.Close()
	if _, err := New(srv.URL+"/api/v1").Settings(context.Background(), "tok"); err != nil {
		t.Fatal(err)
	}
	if body["credentialType"] != "SESSION" || body["credential"] != "tok" || body["settings"] != nil || body["accountName"] != nil {
		t.Errorf("the read: %v", body)
	}
}
