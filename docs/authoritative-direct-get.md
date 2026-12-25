# Authoritative Context Direct-Get

Status: internal Core implementation for [recl #24](https://github.com/kigawa-net/recl/issues/24), not a public REST/MCP API.

```text
Caller bearer credential
  -> SessionAuthenticator (must be supplied by a future verified server)
  -> TrustedContextQueryGateway.get(credential, uuidV7Id)
  -> ContextReader.get(trustedPrincipal, canonicalContextId)
  -> ContextStorage.get(tenant, id)  [authoritative; Fortis later]
  -> Owner / Tenant / Tombstone checks
  -> ContextSnapshot (semantic fields ONLY)
```

The direct lookup never consults Qdrant and is independent of a stale or missing search index. Query results exclude `storageRevision`, `indexedContentRevision`, `indexAction`, `operationReceipts`, and internal owner/tenant fields. An authenticated but unauthorized principal receives the same `NotFound` as a missing/tombstoned Context. An unauthenticated caller receives `Forbidden`, and malformed UUIDv7 is `InvalidRequest`.

The current Core policy is **owner-only**. The owner can fetch historical `superseded` or `archived` Context via explicit ID. This is deliberately distinct from automatic search and pinned-context injection, which must filter lifecycle, validity, sensitivity, ACL and token budget.

Security limitations:
- `SessionAuthenticator` is a test seam. **There is no production token/OIDC verifier or REST/MCP server yet**.
- InMemoryContextStorage is not durable. No production fallback to it is allowed.
- Fortis Adapter must provide linearizable authoritative reads before this code is used in production ([recl #14](https://github.com/kigawa-net/recl/issues/14), [Fortis #44](https://github.com/kigawa-net/fortis/issues/44)).
- Future access policy must include verified grants; search scopes never confer read permission.
- Direct-Get cannot yet enforce temporal-validity windows, document-level sensitivity or revoke service tokens, since those features are not implemented in the Context Aggregate.

Next: add pinned/selection reads via an authoritative enumeration or durable index with proven consistency; an incomplete Qdrant result set is not an authoritative pinned list.

## Public read API slice in `:app` (recl #41/#24)

`ContextApiHandler` mounts a **read-only** Direct Get BFF at
`GET /api/v1/contexts/{contextId}` whenever the recl runtime is enabled
(`RECL_MCP_ENABLED=1` with a configured `RECL_MCP_AUTH=token|oidc` verifier and
storage). The console's Contexts panel calls exactly this path.

- Bearer credentials are verified by the same authenticator as the MCP transport
  (`TokenMcpAuthenticator` or `OidcTokenAuthenticator`); the tenant is fixed at
  startup and never accepted from a request.
- Responses are the semantic fields of `ContextSnapshot`, including `sources` as
  public `SourceCitation` objects (`sourceId`, `type`, `uri`, `locator`,
  `retrievedAtEpochMillis`, `contentDigest`, `trust`, `verification`). Attestation
  evidence, provider identity, receipts, owner/tenant and index bookkeeping are
  never serialized.
- Honest mapping: missing/foreign-owner/tombstoned → identical `404 NOT_FOUND`;
  no/blank/unverified bearer → `401 UNAUTHENTICATED` with `WWW-Authenticate: Bearer`;
  malformed UUIDv7 → `400 INVALID_ID`; storage failure → `503 UNAVAILABLE`.
  Wrong methods → `405` with `Allow: GET, HEAD`; `HEAD` returns headers only.
- No enumeration: the collection path (`/api/v1/contexts`) and deeper paths answer
  `404` with an explicit "enumeration is not supported" message while the
  revision-pinned scan is gated (Fortis #45).
- Storage remains subject to `authoritativeStorageV1` production evidence
  ([production-capability-gate.md](production-capability-gate.md)); with
  `RECL_STORAGE=memory` the process still requires `RECL_MCP_ALLOW_EPHEMERAL=1`.

Tests: `app/src/test/.../ContextApiHandlerTest.kt` (ephemeral loopback server,
InMemory storage, fake `SessionAuthenticator`). This does not make InMemory
storage or the auth verifier production-ready; it wires the read path so the
console no longer calls an unmounted endpoint when the app runs.
