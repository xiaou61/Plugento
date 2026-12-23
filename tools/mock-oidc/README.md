# Mock OIDC Identity Provider

用于 Plugento SSO（OIDC）联调与演示的轻量模拟身份提供方，仅依赖 Go 标准库。

支持：`/.well-known/openid-configuration`、`/authorize`（登录确认页）、`/token`（authorization_code + PKCE S256、client_secret_post）、`/userinfo`、`/jwks`（RS256）、`/healthz`。启动时生成临时 RSA 密钥，服务重启后旧授权码/令牌失效。

## 本地运行

```bash
cd tools/mock-oidc
MOCK_OIDC_ISSUER=http://127.0.0.1:18097 \
MOCK_OIDC_CLIENT_ID=plugento-demo \
MOCK_OIDC_CLIENT_SECRET=dev-secret \
MOCK_OIDC_REDIRECT_URIS=http://127.0.0.1:18095/api/v1/auth/sso/demo-oidc/callback \
go run .
```

## 环境变量

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `MOCK_OIDC_LISTEN` | `127.0.0.1:18097` | 监听地址 |
| `MOCK_OIDC_ISSUER` | `http://127.0.0.1:18097` | 对外 issuer URL，也用于拼接各端点地址 |
| `MOCK_OIDC_PATH_PREFIX` | 从 issuer 路径推导 | 反代前缀（如 `/mock-oidc`） |
| `MOCK_OIDC_CLIENT_ID` | `plugento-demo` | OIDC client_id |
| `MOCK_OIDC_CLIENT_SECRET` | `mock-oidc-dev-secret` | OIDC client_secret（生产/共享环境请覆盖为强随机值） |
| `MOCK_OIDC_REDIRECT_URIS` | 空（允许任意 http(s)，仅本地测试） | 允许的 redirect_uri 白名单，逗号分隔，务必填 Plugento 回调地址 |
| `MOCK_OIDC_USER_SUB` / `_EMAIL` / `_NAME` / `_USERNAME` | `travel01` / `travel01@example.test` / `演示员工 travel01` / `travel01` | 唯一测试账号信息 |

在 Plugento 管理端「企业接入」新增 OIDC 提供方：issuer 填 `MOCK_OIDC_ISSUER`，clientId/clientSecret 与上面一致；Plugento 回调地址为 `<Plugento入口>/api/v1/auth/sso/<providerKey>/callback`，填入 `MOCK_OIDC_REDIRECT_URIS`。

> 仅用于开发、联调和演示，不用于生产环境；真实 IdP 兼容性仍需用 Keycloak/Dex 或企业 OIDC 验证。
