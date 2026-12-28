# MCP over HTTP

`:app` exposes a stateless Streamable HTTP endpoint at **POST /mcp**, backed by the existing `:mcp` tools. The deployed host is `https://recl.kigawa.net`; deployment alone does not enable MCP. Without the environment gates below, `/mcp` returns 404. This change does not deploy or configure the running service.

## Authentication modes

| `RECL_MCP_AUTH` | Authentication | Intended use |
| --- | --- | --- |
| unset or `token` | Constant-time comparison of `RECL_MCP_TOKEN`; fixed tenant and owner | Local development |
| `oidc` | Signed JWT verified against the issuer's JWKS; fixed tenant and per-user identity | OAuth clients such as OpenCode |
| any other value | Startup rejected | Configuration error |

## Environment

| Variable | Required value when enabled |
| --- | --- |
| `RECL_MCP_ENABLED` | `1` enables MCP; unset or any other value leaves it disabled |
| `RECL_MCP_AUTH` | `token` (default) or `oidc` |
| `RECL_MCP_TOKEN` | Token mode only: secret Bearer token, at least 32 characters without whitespace; use a random ASCII token |
| `RECL_MCP_TENANT_ID` | Non-blank tenant ID without whitespace. Fortis requires a canonical lowercase tenant ID. |
| `RECL_MCP_OWNER_ID` | Token mode only: non-blank owner ID without whitespace |
| `RECL_STORAGE` | `memory` (default), `fortis` (embedded single node), or `fortis-remote` (QUIC + mTLS to a Fortis process) |
| `RECL_FORTIS_DIR` | Required writable data directory when `RECL_STORAGE=fortis` |
| `RECL_FORTIS_NODES` | Required when `RECL_STORAGE=fortis-remote`: `nodeId=host:port,nodeId=host:port` |
| `RECL_FORTIS_CA` | Required in `fortis-remote`: PEM of the Fortis server CA |
| `RECL_FORTIS_CLIENT_CERT` | Required in `fortis-remote`: PEM client certificate with a `fortis://client/<principal>` SAN |
| `RECL_FORTIS_CLIENT_KEY` | Required in `fortis-remote`: PEM PKCS#8 private key (unencrypted) |
| `RECL_FORTIS_NODE_ID` | Optional in `fortis-remote`: node to contact first (default: first entry of `RECL_FORTIS_NODES`) |
| `RECL_MCP_ALLOW_EPHEMERAL` | Required as `1` in memory mode to acknowledge storage loss on restart |

When MCP is enabled, the dashboard lists, displays, and counts Context records from the same tenant set by `RECL_MCP_TENANT_ID`.

OIDC mode also accepts:

| Variable | Meaning |
| --- | --- |
| `RECL_OIDC_ISSUER` | Required exact issuer URL, e.g. `https://user.kigawa.net/realms/kigawa-net`; HTTPS required except HTTP on `localhost` or `127.0.0.1` for tests |
| `RECL_OIDC_JWKS_URI` | Optional; defaults to issuer + `/protocol/openid-connect/certs`; same HTTPS / test loopback requirement |
| `RECL_OIDC_AUDIENCE` | Optional comma-separated audiences; a JWT is accepted when `aud` contains at least one (e.g. `recl,https://recl.kigawa.net,https://recl.kigawa.net/mcp` for RFC 8707 resource indicators) |
| `RECL_OIDC_REQUIRED_SCOPE` | Optional single scope required in the space-separated JWT `scope` claim |
| `RECL_PUBLIC_URL` | Optional public resource base URL, e.g. `https://recl.kigawa.net`; HTTPS / test loopback required; enables metadata discovery when configured |

OIDC mode does not require `RECL_MCP_TOKEN` or `RECL_MCP_OWNER_ID`.

Invalid configuration when enabled refuses startup with exit code 2 and a reason on stderr. Credentials are not printed. Supply the token through your secret manager in production; do not put it in source control or enable shell tracing.

## Start and call with a local token

After `./gradlew :app:installDist` with JDK 21:

```sh
export RECL_MCP_ENABLED=1
export RECL_MCP_AUTH=token
export RECL_MCP_TOKEN="$(openssl rand -hex 32)"
export RECL_MCP_TENANT_ID=example-tenant
export RECL_MCP_OWNER_ID=example-owner
export RECL_MCP_ALLOW_EPHEMERAL=1
PORT=8080 app/build/install/app/bin/app
```

In another shell with the same token available (use the HTTPS base URL for a configured remote service):

```sh
export RECL_MCP_URL=http://127.0.0.1:8080/mcp
curl "$RECL_MCP_URL" \
  -H "Authorization: Bearer $RECL_MCP_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  --data '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

curl "$RECL_MCP_URL" \
  -H "Authorization: Bearer $RECL_MCP_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  --data '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
```

The endpoint returns JSON responses with HTTP 200 and notifications with HTTP 202 and an empty body. It does not create sessions or provide an SSE stream. GET, DELETE and other methods return 405 with `Allow: POST`. Missing or invalid Bearer credentials return 401 with `WWW-Authenticate: Bearer` before executing JSON-RPC. Content-Type must be `application/json` (parameters such as `charset=utf-8` are allowed). Bodies over 1 MiB return 413; all responses use `Cache-Control: no-store`.

## Keycloak and OIDC

Example environment (the audience must match the access token issued by your realm):

```sh
export RECL_MCP_ENABLED=1
export RECL_MCP_AUTH=oidc
export RECL_MCP_ALLOW_EPHEMERAL=1
export RECL_MCP_TENANT_ID=example-tenant
export RECL_OIDC_ISSUER=https://user.kigawa.net/realms/kigawa-net
export RECL_PUBLIC_URL=https://recl.kigawa.net
export RECL_OIDC_AUDIENCE=recl
# Optional dedicated scope, configured and issued by Keycloak:
# export RECL_OIDC_REQUIRED_SCOPE=recl:access
PORT=8080 app/build/install/app/bin/app
```

The default JWKS URL is `https://user.kigawa.net/realms/kigawa-net/protocol/openid-connect/certs`. Signatures allow RS256/384/512, PS256/384/512 and ES256/384/512. Verification requires exact `iss`, an unexpired `exp`, a valid `nbf` when present, and `iat` no more than 60 seconds ahead when present. Unsigned tokens are rejected. The user ID is `sub`, falling back to `preferred_username` only when `sub` is empty. The configured tenant applies to all users; request arguments cannot select another tenant.

JWKS are fetched lazily and cached for five minutes. An unknown `kid` triggers one refresh, limited to once per 30 seconds. Connection and request timeouts are five seconds. Failed fetches, malformed JWKS and missing keys fail authentication; token, claim and JWKS contents are not logged.

Keycloak exposes Dynamic Client Registration (DCR) at `https://user.kigawa.net/realms/kigawa-net/clients-registrations/openid-connect`, discoverable through `https://user.kigawa.net/realms/kigawa-net/.well-known/openid-configuration`. The realm's anonymous registration policy allows DCR with restricted client redirect URIs: `trusted-hosts` limits them to `localhost`, `127.0.0.1`, `claude.ai`, `user.kigawa.net` and `*.kigawa.net`, while `host-sending-registration-request-must-match` is disabled so registration works from any client. MCP clients using a loopback callback can therefore register automatically; a pre-registered client is also available (see [OpenCode](#opencode)). See [Keycloak client registration](https://www.keycloak.org/securing-apps/client-registration).

## OAuth discovery

With OIDC and `RECL_PUBLIC_URL` configured, an unauthenticated MCP request receives:

```http
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer resource_metadata="https://recl.kigawa.net/.well-known/oauth-protected-resource"
```

`GET` or `HEAD` on `/.well-known/oauth-protected-resource` and `/.well-known/oauth-protected-resource/mcp` (also with a trailing slash) serves the same protected resource metadata. Other methods return 405. Example JSON:

```json
{
  "resource": "https://recl.kigawa.net",
  "authorization_servers": ["https://user.kigawa.net/realms/kigawa-net"],
  "bearer_methods_supported": ["header"],
  "resource_name": "recl",
  "scopes_supported": ["recl:access"]
}
```

`scopes_supported` is empty when no required scope is configured. Metadata is unavailable (404) when OIDC is disabled. Without `RECL_PUBLIC_URL`, metadata also returns 404, the challenge is simply `Bearer`, and clients must be configured with the authorization server explicitly.

## OpenCode

Anonymous dynamic client registration works for loopback clients (the realm restricts redirect URIs to `localhost` / `127.0.0.1` / `claude.ai` / `*.kigawa.net`), so most MCP clients sign in without extra configuration. To pin a client, use the pre-registered public client **`recl-opencode`** (PKCE S256 enforced; redirect URIs are loopback and `https://recl.kigawa.net/connect/callback`). Full example with the OpenCode V2 `mcp.servers` layout; older versions use `mcp.recl` instead. See [OpenCode MCP configuration](https://dev.opencode.ai/v2/docs/mcp-servers/).

```json
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "servers": {
      "recl": {
        "type": "remote",
        "url": "https://recl.kigawa.net/mcp",
        "oauth": {
          "client_id": "recl-opencode",
          "callback_port": 19876,
          "redirect_uri": "https://recl.kigawa.net/connect/callback",
          "auth_server_metadata_url": "https://user.kigawa.net/realms/kigawa-net/.well-known/openid-configuration",
          "scope": "openid"
        }
      }
    }
  }
}
```

### Browser sign-in from `/connect`

When OpenCode runs in a container or on a remote server, the browser cannot reach the loopback callback listener. The redirect URI above points at a dedicated page instead of a dead loopback port:

1. Start sign-in in OpenCode (**Settings → Extensions → MCP → recl → Sign in**, or `/mcps` in the TUI).
2. Log in at Keycloak. The browser returns to `https://recl.kigawa.net/connect/callback?code=...&state=...`, which shows the full redirect URL with a copy button.
3. Paste that URL into the OpenCode sign-in prompt ("paste the URL it was redirected to below"). OpenCode exchanges the code and stores the credential.

`https://recl.kigawa.net/connect` documents the flow and the config above. The callback page only echoes the query parameters (HTML-escaped, `Cache-Control: no-store`, `Referrer-Policy: no-referrer`); the token exchange happens in OpenCode because only the client holds the PKCE verifier.

If you configure a dedicated required scope, request it as well, for example `"scope": "openid recl:access"`. An audience mapper in Keycloak must supply `recl` when using the example audience above.

A confidential client `recl` (client secret) also exists for tools that perform client authentication; obtain its secret from the Keycloak admin console.

## Claude Code

Claude Code connects to the remote endpoint with its built-in MCP OAuth (DCR with a loopback redirect, which the realm's `trusted-hosts` policy allows):

```sh
claude mcp add --transport http recl https://recl.kigawa.net/mcp
claude mcp list   # expect: ✔ Connected
```

The first connection opens a browser for the Keycloak sign-in (`user.kigawa.net`, realm `kigawa-net`). Manage the server with `/mcp` inside Claude Code, or `claude mcp logout recl` / `claude mcp remove recl` to drop the tokens and registration. See the [Claude Code MCP reference](https://code.claude.com/docs/en/mcp).

## claude.ai connector

Add `https://recl.kigawa.net/mcp` under **Settings → Connectors → Add custom connector**. claude.ai authenticates with its published client metadata URL (`https://claude.ai/oauth/mcp-oauth-client-metadata`) as the client_id; that URL-form client is **pre-registered** in Keycloak because stock Keycloak's `DescriptionConverter` rejects the metadata's `jwt-bearer` grant for public clients (verified 2026-12-19: authorization GET → login → `302` to `https://claude.ai/api/mcp/auth_callback`). Complete the browser sign-in in the `kigawa-net` realm.

## ChatGPT connector

Add `https://recl.kigawa.net/mcp` under **Settings → Connectors → Advanced → Create a custom connector**. ChatGPT uses CIMD with a `chatgpt.com`-hosted metadata document; Keycloak 26.8.3-cimd1 validates it against the trusted domains (`chatgpt.com`, `openai.com`, `oaistatic.com`). Verified up to the ChatGPT connector authorization request on 2026-12-19.

All three clients receive access tokens carrying `aud=recl` through the realm default client scope `recl:audience`. With Keycloak Resource Indicators enabled, requests that send `resource=https://recl.kigawa.net` or `https://recl.kigawa.net/mcp` receive an access token whose `aud` is that resource URL instead; production configures `RECL_OIDC_AUDIENCE=recl,https://recl.kigawa.net,https://recl.kigawa.net/mcp` so either form is accepted.

## Local static token mode

For local static token mode, set `RECL_MCP_TOKEN` in the OpenCode environment and use this server entry:

```json
{
  "type": "remote",
  "url": "http://127.0.0.1:8080/mcp",
  "headers": { "Authorization": "Bearer {env:RECL_MCP_TOKEN}" },
  "oauth": false
}
```

## MCP 2025-11-25 authorization compliance

Status against the [MCP 2025-11-25 authorization specification](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization):

| Requirement | Status |
| --- | --- |
| Protected Resource Metadata (RFC 9728) with `authorization_servers`, advertised via `WWW-Authenticate: resource_metadata` | ✅ Implemented |
| Authorization Server Metadata / OIDC discovery incl. `code_challenge_methods_supported` | ✅ Keycloak advertises `plain` and `S256` |
| Token audience binding and validation (RFC 8707, MUST) | ✅ Enforced: production runs with `RECL_OIDC_AUDIENCE=recl,https://recl.kigawa.net,https://recl.kigawa.net/mcp`. Keycloak Resource Indicators bind `aud` to the requested resource URL; the realm default client scope `recl:audience` supplies `aud=recl` for clients that do not send `resource` |
| Pre-registration (SHOULD) | ✅ Public client `recl-opencode` (PKCE S256) |
| Dynamic Client Registration (MAY) | ✅ Anonymous DCR allowed with loopback/`claude.ai`/`*.kigawa.net` redirect URI restrictions |
| Client ID Metadata Documents (CIMD, SHOULD) | ✅ Keycloak 26.8.3 with the experimental `cimd` feature: AS metadata advertises `client_id_metadata_document_supported`, and a `client-id-uri` client policy condition plus the `client-id-metadata-document` executor fetch and validate the metadata document from a URL-form `client_id`. Runs as custom build `harbor.kigawa.net/library/keycloak:26.8.3-cimd3` (= pure release/26.8 HEAD, no local patches: [keycloak#55366](https://github.com/keycloak/keycloak/pull/55366) for unknown metadata properties such as ChatGPT's `client_ip_ranges_uri` is already merged upstream; stock 26.8.3 lacks it). The `jwt-bearer` grant listed in public-client metadata such as claude.ai's is handled by the upstream client-policy option `accept-public-client-with-confidential-client-only-grant=true` on the `client-id-metadata-document` executor (merged in [keycloak#50411](https://github.com/keycloak/keycloak/pull/50411)), which strips confidential-only grants from public-client metadata at CIMD resolution instead of failing — verified with [`docs/cimd/jwt-bearer-client-metadata.json`](cimd/jwt-bearer-client-metadata.json). Trusted domains for `client_id` URLs and URL-valued metadata/redirect properties: `claude.ai`, `anthropic.com`, `vscode.dev`, `raw.githubusercontent.com`, `*.github.io`, `github.com`, `chatgpt.com`, `openai.com`, `oaistatic.com` and loopback (`127.0.0.1`, `localhost`, `::1`). Verified end-to-end with the ChatGPT connector authorization request. Example document: [`docs/cimd/example-client-metadata.json`](cimd/example-client-metadata.json). |
| `resource` parameter from clients (RFC 8707) | ✅ Keycloak `resource-indicators` feature processes `resource` for allow-listed MCP URLs and binds `aud` to the requested URL (`https://recl.kigawa.net` or `https://recl.kigawa.net/mcp`). Unlisted resources are rejected with `invalid_target`. |

Access tokens are only accepted when `aud` contains one of the configured audiences (`recl`, `https://recl.kigawa.net`, `https://recl.kigawa.net/mcp`); tokens without any of them receive 401.

## Production status and limitations

In memory mode, Contexts and request deduplication records disappear on restart. The optional [embedded Fortis mode](fortis-inproc.md) preserves them on one node with a persistent volume. `search_context` is disabled; use exact UUIDv7 IDs with `get_context` or `get_pinned_contexts` instead. The pinned-context budget counts `title.length + summary.length + content.length`; this character heuristic is not a model tokenizer.

Fortis remote storage bindings are not implemented. OIDC JWT verification is implemented, but live Keycloak/OpenCode interoperability, realm audience/scope mappings and production authorization policy still need deployment validation. Token mode uses a single fixed server-side Principal (tenant and owner from the environment) for all calls authenticated with the shared token. Tenant and owner cannot be selected by request arguments. Use HTTPS for remote access and treat the token as granting that Principal's access to every enabled tool.

Without `RECL_OIDC_AUDIENCE`, tokens issued for other clients in the same realm may also be accepted. For production, configure `RECL_OIDC_AUDIENCE` or a dedicated `RECL_OIDC_REQUIRED_SCOPE`; `openid` alone does not isolate recl access. JWT verification does not provide immediate revocation or token introspection.

When MCP is enabled, the dashboard reports `modules.mcp` as `running` and `modules.mcpStorage` as `in-memory (ephemeral)` or `fortis (in-process, single-node, durable)`. When MCP is disabled, both fields report `not_configured`.
