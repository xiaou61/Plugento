package main

import (
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"io"
	"math/big"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func testServer(t *testing.T) *Server {
	t.Helper()
	srv, err := newServer(Config{
		Issuer:       "http://mock-idp.test",
		ClientID:     "plugento-demo",
		ClientSecret: "test-secret",
		RedirectURIs: []string{"http://plugento.test/api/v1/auth/sso/demo/callback"},
		User: User{
			Sub:      "travel01",
			Email:    "travel01@example.test",
			Name:     "演示员工",
			Username: "travel01",
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	return srv
}

func TestAuthorizationCodePKCEFlow(t *testing.T) {
	srv := testServer(t)
	ts := httptest.NewServer(srv.handler())
	defer ts.Close()

	verifier := "verifier-1234567890-abcdef"
	challenge := s256(verifier)
	redirectURI := "http://plugento.test/api/v1/auth/sso/demo/callback"
	authorizeURL := ts.URL + "/authorize?client_id=plugento-demo&response_type=code&scope=" +
		url.QueryEscape("openid profile email") + "&state=state-1&nonce=nonce-1&redirect_uri=" +
		url.QueryEscape(redirectURI) + "&code_challenge=" + url.QueryEscape(challenge) + "&code_challenge_method=S256"

	resp, err := http.Get(authorizeURL)
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(body), "继续登录") {
		t.Fatalf("authorize page status=%d body=%s", resp.StatusCode, body)
	}

	form := url.Values{
		"client_id":             {"plugento-demo"},
		"redirect_uri":          {redirectURI},
		"response_type":         {"code"},
		"scope":                 {"openid profile email"},
		"state":                 {"state-1"},
		"nonce":                 {"nonce-1"},
		"code_challenge":        {challenge},
		"code_challenge_method": {"S256"},
	}
	client := &http.Client{CheckRedirect: func(req *http.Request, via []*http.Request) error { return http.ErrUseLastResponse }}
	resp, err = client.PostForm(ts.URL+"/authorize", form)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusFound {
		t.Fatalf("authorize post status=%d", resp.StatusCode)
	}
	location, err := url.Parse(resp.Header.Get("Location"))
	if err != nil {
		t.Fatal(err)
	}
	if location.Query().Get("state") != "state-1" || location.Query().Get("code") == "" {
		t.Fatalf("bad redirect: %s", location.String())
	}
	code := location.Query().Get("code")

	// wrong PKCE verifier must fail
	bad := url.Values{"grant_type": {"authorization_code"}, "code": {code}, "redirect_uri": {redirectURI},
		"client_id": {"plugento-demo"}, "client_secret": {"test-secret"}, "code_verifier": {"wrong"}}
	resp, err = client.PostForm(ts.URL+"/token", bad)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("wrong verifier status=%d", resp.StatusCode)
	}

	// with wrong verifier the code was consumed above; issue a fresh code
	resp, err = client.PostForm(ts.URL+"/authorize", form)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	location, _ = url.Parse(resp.Header.Get("Location"))
	code = location.Query().Get("code")

	tokenForm := url.Values{"grant_type": {"authorization_code"}, "code": {code}, "redirect_uri": {redirectURI},
		"client_id": {"plugento-demo"}, "client_secret": {"test-secret"}, "code_verifier": {verifier}}
	resp, err = client.PostForm(ts.URL+"/token", tokenForm)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		b, _ := io.ReadAll(resp.Body)
		t.Fatalf("token status=%d body=%s", resp.StatusCode, b)
	}
	var tokens struct {
		AccessToken string `json:"access_token"`
		IDToken     string `json:"id_token"`
		TokenType   string `json:"token_type"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&tokens); err != nil {
		t.Fatal(err)
	}
	if tokens.AccessToken == "" || tokens.IDToken == "" || tokens.TokenType != "Bearer" {
		t.Fatalf("unexpected token response: %+v", tokens)
	}

	claims := verifyIDToken(t, ts.URL, tokens.IDToken)
	if claims["sub"] != "travel01" || claims["iss"] != "http://mock-idp.test" || claims["aud"] != "plugento-demo" {
		t.Fatalf("unexpected claims: %+v", claims)
	}

	req, _ := http.NewRequest(http.MethodGet, ts.URL+"/userinfo", nil)
	req.Header.Set("Authorization", "Bearer "+tokens.AccessToken)
	resp, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("userinfo status=%d", resp.StatusCode)
	}
	var info map[string]any
	if err := json.NewDecoder(resp.Body).Decode(&info); err != nil {
		t.Fatal(err)
	}
	if info["sub"] != "travel01" || info["email"] != "travel01@example.test" {
		t.Fatalf("unexpected userinfo: %+v", info)
	}
}

func verifyIDToken(t *testing.T, baseURL, token string) map[string]any {
	t.Helper()
	parts := strings.Split(token, ".")
	if len(parts) != 3 {
		t.Fatalf("bad id_token")
	}
	resp, err := http.Get(baseURL + "/jwks")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var jwks struct {
		Keys []struct {
			Kid string `json:"kid"`
			N   string `json:"n"`
			E   string `json:"e"`
		} `json:"keys"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&jwks); err != nil {
		t.Fatal(err)
	}
	if len(jwks.Keys) != 1 {
		t.Fatalf("jwks keys=%d", len(jwks.Keys))
	}
	nBytes, _ := base64.RawURLEncoding.DecodeString(jwks.Keys[0].N)
	eBytes, _ := base64.RawURLEncoding.DecodeString(jwks.Keys[0].E)
	pub := &rsa.PublicKey{N: new(big.Int).SetBytes(nBytes), E: int(new(big.Int).SetBytes(eBytes).Int64())}
	sig, err := base64.RawURLEncoding.DecodeString(parts[2])
	if err != nil {
		t.Fatal(err)
	}
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	if err := rsa.VerifyPKCS1v15(pub, crypto.SHA256, digest[:], sig); err != nil {
		t.Fatalf("verify id_token: %v", err)
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		t.Fatal(err)
	}
	var claims map[string]any
	if err := json.Unmarshal(payload, &claims); err != nil {
		t.Fatal(err)
	}
	return claims
}
