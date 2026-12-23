// Mock OIDC Identity Provider for Plugento SSO integration and demos.
// It implements discovery, authorization code + PKCE (S256), RS256 id_token/JWKS and userinfo.
package main

import (
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/json"
	"html/template"
	"log"
	"math/big"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
)

type User struct {
	Sub      string
	Email    string
	Name     string
	Username string
}

type Config struct {
	Addr         string
	Issuer       string
	PathPrefix   string
	ClientID     string
	ClientSecret string
	RedirectURIs []string
	User         User
}

type authCode struct {
	ClientID     string
	RedirectURI  string
	Challenge    string
	ChallengeAlg string
	Nonce        string
	Scope        string
	User         User
	ExpiresAt    time.Time
}

type accessToken struct {
	User      User
	Scope     string
	ExpiresAt time.Time
}

type Server struct {
	cfg        Config
	privateKey *rsa.PrivateKey
	kid        string
	mu         sync.Mutex
	codes      map[string]authCode
	tokens     map[string]accessToken
}

func newServer(cfg Config) (*Server, error) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return nil, err
	}
	kidSum := sha256.Sum256(key.PublicKey.N.Bytes())
	s := &Server{
		cfg:        cfg,
		privateKey: key,
		kid:        base64.RawURLEncoding.EncodeToString(kidSum[:8]),
		codes:      make(map[string]authCode),
		tokens:     make(map[string]accessToken),
	}
	return s, nil
}

func env(key, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(key)); value != "" {
		return value
	}
	return fallback
}

func loadConfig() Config {
	issuer := strings.TrimRight(env("MOCK_OIDC_ISSUER", "http://127.0.0.1:18097"), "/")
	prefix := strings.TrimRight(env("MOCK_OIDC_PATH_PREFIX", ""), "/")
	if prefix == "" {
		if u, err := url.Parse(issuer); err == nil {
			prefix = strings.TrimRight(u.Path, "/")
		}
	}
	var redirects []string
	for _, item := range strings.Split(env("MOCK_OIDC_REDIRECT_URIS", ""), ",") {
		if item = strings.TrimSpace(item); item != "" {
			redirects = append(redirects, item)
		}
	}
	return Config{
		Addr:         env("MOCK_OIDC_LISTEN", "127.0.0.1:18097"),
		Issuer:       issuer,
		PathPrefix:   prefix,
		ClientID:     env("MOCK_OIDC_CLIENT_ID", "plugento-demo"),
		ClientSecret: env("MOCK_OIDC_CLIENT_SECRET", "mock-oidc-dev-secret"),
		RedirectURIs: redirects,
		User: User{
			Sub:      env("MOCK_OIDC_USER_SUB", "travel01"),
			Email:    env("MOCK_OIDC_USER_EMAIL", "travel01@example.test"),
			Name:     env("MOCK_OIDC_USER_NAME", "演示员工 travel01"),
			Username: env("MOCK_OIDC_USER_USERNAME", "travel01"),
		},
	}
}

func (s *Server) handler() http.Handler {
	mux := http.NewServeMux()
	base := s.cfg.PathPrefix
	mux.HandleFunc("GET "+base+"/.well-known/openid-configuration", s.discovery)
	mux.HandleFunc("GET "+base+"/authorize", s.authorizeGet)
	mux.HandleFunc("POST "+base+"/authorize", s.authorizePost)
	mux.HandleFunc("POST "+base+"/token", s.token)
	mux.HandleFunc("GET "+base+"/userinfo", s.userinfo)
	mux.HandleFunc("GET "+base+"/jwks", s.jwks)
	mux.HandleFunc("GET "+base+"/healthz", s.health)
	return mux
}

func (s *Server) discovery(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"issuer":                                s.cfg.Issuer,
		"authorization_endpoint":                s.cfg.Issuer + "/authorize",
		"token_endpoint":                        s.cfg.Issuer + "/token",
		"userinfo_endpoint":                     s.cfg.Issuer + "/userinfo",
		"jwks_uri":                              s.cfg.Issuer + "/jwks",
		"response_types_supported":              []string{"code"},
		"subject_types_supported":               []string{"public"},
		"id_token_signing_alg_values_supported": []string{"RS256"},
		"scopes_supported":                      []string{"openid", "profile", "email"},
		"token_endpoint_auth_methods_supported": []string{"client_secret_post"},
		"code_challenge_methods_supported":      []string{"S256"},
	})
}

func (s *Server) health(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

type authorizeParams struct {
	ClientID     string
	RedirectURI  string
	ResponseType string
	Scope        string
	State        string
	Nonce        string
	Challenge    string
	ChallengeAlg string
}

func parseAuthorizeParams(values url.Values) authorizeParams {
	return authorizeParams{
		ClientID:     values.Get("client_id"),
		RedirectURI:  values.Get("redirect_uri"),
		ResponseType: values.Get("response_type"),
		Scope:        values.Get("scope"),
		State:        values.Get("state"),
		Nonce:        values.Get("nonce"),
		Challenge:    values.Get("code_challenge"),
		ChallengeAlg: values.Get("code_challenge_method"),
	}
}

func (s *Server) validateAuthorize(p authorizeParams) string {
	if p.ResponseType != "" && p.ResponseType != "code" {
		return "response_type 必须为 code"
	}
	if p.ClientID != s.cfg.ClientID {
		return "未知的 client_id"
	}
	if !s.redirectAllowed(p.RedirectURI) {
		return "redirect_uri 不在白名单内"
	}
	if p.State == "" {
		return "缺少 state"
	}
	if p.Challenge != "" && p.ChallengeAlg != "S256" {
		return "仅支持 PKCE S256"
	}
	if p.Challenge == "" {
		return "缺少 PKCE code_challenge"
	}
	return ""
}

func (s *Server) redirectAllowed(redirectURI string) bool {
	u, err := url.Parse(redirectURI)
	if err != nil || (u.Scheme != "https" && u.Scheme != "http") || u.Host == "" {
		return false
	}
	if len(s.cfg.RedirectURIs) == 0 {
		return true
	}
	for _, allowed := range s.cfg.RedirectURIs {
		if redirectURI == allowed {
			return true
		}
	}
	return false
}

var loginTemplate = template.Must(template.New("login").Parse(`<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Mock OIDC 登录</title>
<style>
body{font-family:system-ui,-apple-system,"Segoe UI",sans-serif;background:#f4f7fb;color:#0f172a;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0}
.card{background:#fff;border-radius:16px;padding:32px;width:min(420px,90vw);box-shadow:0 18px 50px rgba(15,23,42,.12)}
h1{font-size:20px;margin:0 0 8px}p{color:#64748b;font-size:14px;line-height:1.6;margin:0 0 20px}
.user{border:1px solid #dbe4f0;border-radius:10px;padding:12px 14px;margin-bottom:18px;font-size:14px}
.user strong{display:block;font-size:15px;margin-bottom:4px}
button{width:100%;border:0;border-radius:10px;background:#2563eb;color:#fff;font-size:15px;padding:12px;cursor:pointer}
button:hover{background:#1d4ed8}.hint{font-size:12px;color:#94a3b8;margin-top:14px}
</style></head><body>
<div class="card">
<h1>Mock OIDC 登录</h1>
<p>这是一个用于 Plugento SSO 联调/演示的模拟身份提供方，仅有一个测试账号。</p>
<div class="user"><strong>{{.Name}}</strong>{{.Email}} · {{.Username}}</div>
<form method="post" action="{{.Action}}">
<input type="hidden" name="client_id" value="{{.ClientID}}">
<input type="hidden" name="redirect_uri" value="{{.RedirectURI}}">
<input type="hidden" name="response_type" value="code">
<input type="hidden" name="scope" value="{{.Scope}}">
<input type="hidden" name="state" value="{{.State}}">
<input type="hidden" name="nonce" value="{{.Nonce}}">
<input type="hidden" name="code_challenge" value="{{.Challenge}}">
<input type="hidden" name="code_challenge_method" value="{{.ChallengeAlg}}">
<button type="submit">继续登录为 {{.Username}}</button>
</form>
<div class="hint">仅用于开发/演示，请勿用于生产环境。</div>
</div></body></html>`))

func (s *Server) authorizeGet(w http.ResponseWriter, r *http.Request) {
	p := parseAuthorizeParams(r.URL.Query())
	if msg := s.validateAuthorize(p); msg != "" {
		http.Error(w, msg, http.StatusBadRequest)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	data := map[string]any{
		"Action":       s.cfg.Issuer + "/authorize",
		"ClientID":     p.ClientID,
		"RedirectURI":  p.RedirectURI,
		"Scope":        p.Scope,
		"State":        p.State,
		"Nonce":        p.Nonce,
		"Challenge":    p.Challenge,
		"ChallengeAlg": p.ChallengeAlg,
		"Email":        s.cfg.User.Email,
		"Name":         s.cfg.User.Name,
		"Username":     s.cfg.User.Username,
	}
	if err := loginTemplate.Execute(w, data); err != nil {
		log.Printf("render authorize page: %v", err)
	}
}

func (s *Server) authorizePost(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "invalid form", http.StatusBadRequest)
		return
	}
	p := parseAuthorizeParams(r.PostForm)
	if msg := s.validateAuthorize(p); msg != "" {
		http.Error(w, msg, http.StatusBadRequest)
		return
	}
	code, err := randomToken(24)
	if err != nil {
		http.Error(w, "server error", http.StatusInternalServerError)
		return
	}
	s.mu.Lock()
	s.codes[code] = authCode{
		ClientID:     p.ClientID,
		RedirectURI:  p.RedirectURI,
		Challenge:    p.Challenge,
		ChallengeAlg: p.ChallengeAlg,
		Nonce:        p.Nonce,
		Scope:        p.Scope,
		User:         s.cfg.User,
		ExpiresAt:    time.Now().Add(5 * time.Minute),
	}
	s.mu.Unlock()
	target, err := url.Parse(p.RedirectURI)
	if err != nil {
		http.Error(w, "invalid redirect_uri", http.StatusBadRequest)
		return
	}
	query := target.Query()
	query.Set("code", code)
	query.Set("state", p.State)
	target.RawQuery = query.Encode()
	http.Redirect(w, r, target.String(), http.StatusFound)
}

type tokenResponse struct {
	AccessToken string `json:"access_token"`
	TokenType   string `json:"token_type"`
	ExpiresIn   int    `json:"expires_in"`
	IDToken     string `json:"id_token"`
	Scope       string `json:"scope,omitempty"`
}

func (s *Server) token(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		writeOAuthError(w, http.StatusBadRequest, "invalid_request", "请求体格式错误")
		return
	}
	if r.PostForm.Get("grant_type") != "authorization_code" {
		writeOAuthError(w, http.StatusBadRequest, "unsupported_grant_type", "仅支持 authorization_code")
		return
	}
	codeValue := r.PostForm.Get("code")
	s.mu.Lock()
	code, ok := s.codes[codeValue]
	if ok {
		delete(s.codes, codeValue)
	}
	s.mu.Unlock()
	if !ok || code.ExpiresAt.Before(time.Now()) {
		writeOAuthError(w, http.StatusBadRequest, "invalid_grant", "授权码无效或已过期")
		return
	}
	if subtle.ConstantTimeCompare([]byte(r.PostForm.Get("client_id")), []byte(code.ClientID)) != 1 ||
		r.PostForm.Get("client_id") != s.cfg.ClientID {
		writeOAuthError(w, http.StatusUnauthorized, "invalid_client", "client_id 不匹配")
		return
	}
	if subtle.ConstantTimeCompare([]byte(r.PostForm.Get("client_secret")), []byte(s.cfg.ClientSecret)) != 1 {
		writeOAuthError(w, http.StatusUnauthorized, "invalid_client", "client_secret 不匹配")
		return
	}
	if r.PostForm.Get("redirect_uri") != code.RedirectURI {
		writeOAuthError(w, http.StatusBadRequest, "invalid_grant", "redirect_uri 不匹配")
		return
	}
	if code.Challenge != "" {
		verifier := r.PostForm.Get("code_verifier")
		if verifier == "" || s256(verifier) != code.Challenge {
			writeOAuthError(w, http.StatusBadRequest, "invalid_grant", "PKCE code_verifier 校验失败")
			return
		}
	}
	access, err := randomToken(32)
	if err != nil {
		writeOAuthError(w, http.StatusInternalServerError, "server_error", "生成令牌失败")
		return
	}
	idToken, err := s.signIDToken(code)
	if err != nil {
		writeOAuthError(w, http.StatusInternalServerError, "server_error", "签发 id_token 失败")
		return
	}
	s.mu.Lock()
	s.tokens[access] = accessToken{User: code.User, Scope: code.Scope, ExpiresAt: time.Now().Add(time.Hour)}
	s.mu.Unlock()
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, http.StatusOK, tokenResponse{
		AccessToken: access,
		TokenType:   "Bearer",
		ExpiresIn:   3600,
		IDToken:     idToken,
		Scope:       code.Scope,
	})
}

func (s *Server) signIDToken(code authCode) (string, error) {
	header := map[string]any{"alg": "RS256", "typ": "JWT", "kid": s.kid}
	now := time.Now()
	claims := map[string]any{
		"iss":                s.cfg.Issuer,
		"sub":                code.User.Sub,
		"aud":                s.cfg.ClientID,
		"iat":                now.Unix(),
		"exp":                now.Add(time.Hour).Unix(),
		"email":              code.User.Email,
		"email_verified":     true,
		"name":               code.User.Name,
		"preferred_username": code.User.Username,
	}
	if code.Nonce != "" {
		claims["nonce"] = code.Nonce
	}
	headerJSON, err := json.Marshal(header)
	if err != nil {
		return "", err
	}
	claimsJSON, err := json.Marshal(claims)
	if err != nil {
		return "", err
	}
	signingInput := base64.RawURLEncoding.EncodeToString(headerJSON) + "." + base64.RawURLEncoding.EncodeToString(claimsJSON)
	digest := sha256.Sum256([]byte(signingInput))
	sig, err := rsa.SignPKCS1v15(rand.Reader, s.privateKey, crypto.SHA256, digest[:])
	if err != nil {
		return "", err
	}
	return signingInput + "." + base64.RawURLEncoding.EncodeToString(sig), nil
}

func (s *Server) userinfo(w http.ResponseWriter, r *http.Request) {
	auth := strings.TrimSpace(r.Header.Get("Authorization"))
	if !strings.HasPrefix(strings.ToLower(auth), "bearer ") {
		w.Header().Set("WWW-Authenticate", "Bearer")
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "invalid_token"})
		return
	}
	token := strings.TrimSpace(auth[7:])
	s.mu.Lock()
	info, ok := s.tokens[token]
	s.mu.Unlock()
	if !ok || info.ExpiresAt.Before(time.Now()) {
		w.Header().Set("WWW-Authenticate", "Bearer")
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "invalid_token"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"sub":                info.User.Sub,
		"email":              info.User.Email,
		"email_verified":     true,
		"name":               info.User.Name,
		"preferred_username": info.User.Username,
	})
}

func (s *Server) jwks(w http.ResponseWriter, r *http.Request) {
	public := s.privateKey.PublicKey
	e := big.NewInt(int64(public.E))
	writeJSON(w, http.StatusOK, map[string]any{
		"keys": []map[string]any{{
			"kty": "RSA",
			"use": "sig",
			"alg": "RS256",
			"kid": s.kid,
			"n":   base64.RawURLEncoding.EncodeToString(public.N.Bytes()),
			"e":   base64.RawURLEncoding.EncodeToString(e.Bytes()),
		}},
	})
}

func s256(value string) string {
	sum := sha256.Sum256([]byte(value))
	return base64.RawURLEncoding.EncodeToString(sum[:])
}

func randomToken(size int) (string, error) {
	buf := make([]byte, size)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeOAuthError(w http.ResponseWriter, status int, code, description string) {
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, status, map[string]string{"error": code, "error_description": description})
}

func main() {
	cfg := loadConfig()
	if len(cfg.RedirectURIs) == 0 {
		log.Printf("[warn] MOCK_OIDC_REDIRECT_URIS 为空，将允许任意 http(s) redirect_uri；仅限本地测试")
	}
	srv, err := newServer(cfg)
	if err != nil {
		log.Fatalf("初始化 mock OIDC 失败: %v", err)
	}
	log.Printf("mock-oidc listening on %s (issuer=%s, client_id=%s, user=%s)", cfg.Addr, cfg.Issuer, cfg.ClientID, cfg.User.Username)
	if err := http.ListenAndServe(cfg.Addr, srv.handler()); err != nil {
		log.Fatalf("HTTP 服务异常: %v", err)
	}
}
