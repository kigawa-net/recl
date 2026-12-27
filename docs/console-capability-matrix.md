# Memory Console — capability matrix, DTO contract, state/policy matrix (recl #40 P0)

> Status: **design baseline (P0)** for the Memory Console epic (recl #40), written after
> the P1 shell ([#41](https://github.com/kigawa-net/recl/issues/41)) and alongside the
> P2–P4 issues (#42–#46). Screen wireframes and flows live in
> [console-ui-design.md](console-ui-design.md); the technology choice is
> [ADR 0001](adr/0001-console-frontend.md).
>
> This document records **what is implemented, what is test-only, and what is only
> designed**. Nothing here makes a capability production-ready; enablement is governed
> by [production-capability-gate.md](production-capability-gate.md) and the
> [enablement runbook](production-capability-enablement-runbook.md).

## 1. Sources of truth

| Layer | Source of truth | Notes |
| --- | --- | --- |
| Domain state | `core` `ContextAggregate` (`Context.kt`, `ContextSource.kt`) | One authoritative key per Context; owner/tenant/status/sources/sensitivity/validity/contentRevision all live here |
| Live capability status | `core` `ProductionCapability` + `CapabilityGate` (`ProductionCapability.kt`) | Fail-closed: only `EvidenceSource.PRODUCTION_E2E` yields `ENABLED`; the default gate has no evidence, so everything resolves `DISABLED` |
| Authoritative read view | `core` `ContextSnapshot` / `ContextReader` / `SourceCitation` | Direct Get only; never consults Qdrant; excludes `storageRevision`, receipts, index bookkeeping, owner/tenant |
| Pinned selection | `core` `PinnedContextReader` + `ContextStorage.enumerateTenant` | Requires a complete authoritative enumeration (`Complete` / `Unavailable` / `TooLarge`, never a partial success) |
| Mutation contract | `core` `TrustedMutationGateway` + `recl.mutation.v4` digest | CAS + receipt replay; `OUTCOME_UNKNOWN` is never treated as failed |
| Verification evidence | `core` `SourceVerificationService` / `VerificationEvidence` | Internal only; public view is `SourceCitation` |
| Relations | `core/ontology` `RelationType` / `KnowledgeGraph` | **Not persisted**: `ContextAggregate` has no relations field (`recl.mutation.v5` pending) |
| Derived search index | Qdrant + `IndexReconciler` | Not a source of truth; candidate retrieval only, re-verified by the authoritative store |
| Test-only REST slice | `:api-rest` `ContextRestApi` | Not mounted in `app/Main.kt`; InMemory + fake authenticator only |
| Console shell | `:console` (Kobweb) + `ConsoleStatic` in `:app` | Static dist served at `/console`; OIDC config injected from env |

## 2. Capability gate and console states

`CapabilityGate.statusOf(capability)` drives what the console may show:

| Gate status | Console presentation | Data shown |
| --- | --- | --- |
| `ENABLED` | Feature active (subject to server authorization) | Authoritative response from the BFF |
| `DISABLED` | `Unsupported` panel / read-only disabled control | **none** (no placeholder numbers, no cached list) |
| `UNSUPPORTED` | `Unsupported` with the provider's reason | **none** |
| `UNAVAILABLE` | `Unavailable` banner, no stale copy | **none** |

The eight tracked capabilities and the console areas they block:

| Capability (`wireName`) | Owner | Current status in `CapabilityGate` (no production evidence registered) | Console areas blocked |
| --- | --- | --- | --- |
| `authoritativeStorageV1` | :core/:storage-fortis | `DISABLED` (Fortis #33/#34 pending) | Direct Get, Search re-verification, Pinned, Operations, all mutations |
| `consistentPinnedEnumerationV1` | :storage-fortis | `DISABLED` (Fortis #45 open) | Context enumeration, Pinned preview, Overview counts, Search candidate scan |
| `searchIndexV1` | :index/:core | `DISABLED` (Qdrant adapter/schema not implemented; Fortis #45 open) | Search candidates/freshness, Overview index lag, Operations index health |
| `verifiedGitHubSourceV1` | :source-github | `DISABLED` (test adapter only) | Sources/Provenance `VERIFIED` display, re-verify action |
| `pinnedContextsV1` | :mcp/:api-rest | `DISABLED` (test adapter only) | Pinned preview selection/budget |
| `promptOutputBarrierV1` | :core | `DISABLED` (Kivra #87 pending) | none directly (Operations may show its status) |
| `durableDispatchReceiptV1` | :core | `DISABLED` (Kivra #87/#91 pending) | none directly (Operations may show UNKNOWN dispatch state) |
| `mutationV1` | :core/:storage-fortis | `DISABLED` (InMemory only) | #44 edit/pin/supersede/delete/UNKNOWN resolution |

Explicit gaps that remain:

- **`searchIndexV1` is inventoried but has no provider implementation yet.** Qdrant
  adapter/schema and the index worker are not implemented (#5/#6/#10), and its
  production evidence is empty, so it resolves `DISABLED`. Search must stay
  `Unsupported` until the adapter exists and production E2E evidence is registered;
  the console must not infer "search is fine" from Qdrant being up.
- **Console auth and BFF wiring are not production capabilities.** OIDC Code+PKCE in
  the console and `OidcTokenAuthenticator` in `:app` exist, and a **read-only Direct
  Get BFF is mounted** at `GET /api/v1/contexts/{id}` whenever
  `RECL_MCP_ENABLED=1` with a configured `token|oidc` verifier and storage
  (`ContextApiHandler`, `docs/authoritative-direct-get.md`) and a **capability status
  readout** at `GET /api/v1/capabilities` (`CapabilityApiHandler`, backed by the
  fail-closed `CapabilityGate`, rendered by the Operations panel). These are the
  slices the console calls today; reads remain gated by `authoritativeStorageV1`
  production evidence and there is still no enumeration, search, pinned, provider
  health/index/audit, or mutation endpoint. The test-only `:api-rest` slice remains
  unmounted and serves `/contexts` without the `/api/v1` prefix.

## 3. Screen × data capability matrix

Status legend: **Impl** = implemented and tested in this repo; **Test-only** =
only in InMemory/test adapter, never production-ready; **Designed** = contract
defined here, no implementation; **Blocked** = depends on external issue.

### 3.1 Overview (`/console/`, #40/#46)

| Display | Source of truth | Frontend DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Context count | authoritative tenant enumeration | `OverviewDto.contextCount: int?` | Designed (no BFF) | `consistentPinnedEnumerationV1` + `authoritativeStorageV1` | #46 / #14 / Fortis #45 |
| Needs-verification count | authoritative sources per Context | `OverviewDto.unverifiedSources: int?` | Designed | `verifiedGitHubSourceV1` + scan | #43 / #32 |
| Pinned count | pinned selection result | `OverviewDto.pinnedCount: int?` | Designed | `pinnedContextsV1` + `consistentPinnedEnumerationV1` | #45 / #26 |
| Index lag | index reconciliation state | `OverviewDto.indexLag: { indexed, content, lagging: bool }?` | Test-only reconciler (`index-reconciliation.md`); no Qdrant adapter | `searchIndexV1` | #5 / #46 |
| UNKNOWN mutations | operation receipt/lookup state | `OverviewDto.unknownMutations: int?` | Test-only core; result lookup endpoint absent (`rest-context-api.md`) | `durableDispatchReceiptV1` / `mutationV1` | #16 / #61 / #46 |
| Store / provider health | `CapabilityGate` + health probe | `OverviewDto.capabilities: [{ name, status }]` | Designed | local `CapabilityGate` (status only) | #65 / #46 |

While any tile's capability is disabled the whole panel stays `Unsupported` (no
per-tile fake zeros). An enabled tile must show its freshness timestamp and source.

### 3.2 Search (`/console/search`, #42)

| Display / behavior | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Query, filters, sort, limit, pagination | server search request | `SearchRequestDto` (query, kind/status/sensitivity/validity/sourceVerification/scope filters, sort, limit, cursor) | Designed; no search API in code (`core` has no search port) | `searchIndexV1` | #6 / #42 |
| Candidate retrieval | Qdrant projection | — (candidate IDs only, server-internal) | Blocked (Qdrant adapter/schema not implemented) | `searchIndexV1` | #5 / #10 |
| Authoritative re-read & ACL | `ContextReader` per candidate | `SearchResultDto.context` (`ContextDetailDto`) | Test-only Direct Get reader | `authoritativeStorageV1` | #24 / #42 |
| Exact vs semantic mode | provider capability | `SearchResultDto.mode: "exact" \| "semantic"` | Designed | provider capability | #42 |
| Index freshness | projection vs content revision | `SearchResultDto.indexedContentRevision: int?`, `projectionFreshness: "current" \| "stale" \| "unknown"` | Designed (reconciler tracks ACK) | `consistentPinnedEnumerationV1` / index | #5 / #42 |
| Degraded / unsupported banner | search capability + provider health | `SearchResponseDto.degraded: { reason, exactFallback: bool }?` | Designed | — | #42 |

### 3.3 Contexts / Direct Get (`/console/contexts`, #41 — Impl frontend; API Test-only)

| Display | Source of truth | Frontend DTO field | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| id/kind/status/title/summary/content/scopes | `ContextSnapshot` | `ContextDetailDto` (existing console parses these) | **Impl** read-only BFF in `:app` (`GET /api/v1/contexts/{id}`); storage Test-only | `authoritativeStorageV1` | #24 / #41 |
| contentRevision | `ContextSnapshot.contentRevision` | same | Test-only | `authoritativeStorageV1` | #41 |
| sensitivity | `ContextSnapshot.sensitivity` | same (`public\|internal\|confidential`; `restricted` never persisted) | Test-only | `authoritativeStorageV1` | #28 / #41 |
| validity bounds | `ContextSnapshot.validFrom/Until` | same | Test-only | `authoritativeStorageV1` | #28 / #41 |
| sources[] | `ContextSnapshot.sources` (`SourceCitation`) | `sources: [SourceCitationDto]` | Core Impl; **serialized by the `:app` read BFF** (`:api-rest` slice still omits it) | `authoritativeStorageV1`; verified states need `verifiedGitHubSourceV1` | #30 / #43 |
| pinned | `ContextAggregate.pinned` | `pinned: bool` (proposed; absent from `ContextSnapshot`) | Core Impl, not in snapshot DTO | `mutationV1` for edits | #26 / #44 |
| indexedContentRevision | projection ACK | `index.indexedContentRevision: int?` | Test-only reconciler; not in snapshot DTO | `searchIndexV1` | #5 / #41 |
| relations[] | persisted relations | `relations: [RelationDto]` | Blocked (in-memory ontology only, `recl.mutation.v5`) | relation persistence + auth | #46 / docs/ontology.md |
| tombstone/lifecycle | aggregate `deleted` + lifecycle | not in public read DTO; Direct Get returns 404 for tombstoned | Test-only | #16 / #44 | #44 |
| enumeration list | revision-pinned scan | absent (panel renders `Unsupported`) | Blocked (Fortis #45) | `consistentPinnedEnumerationV1` | #14 / #41 |

### 3.4 Sources / Provenance (`/console/sources` + Context Inspector, #43)

| Display | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| sourceId/type/uri/locator/retrievedAt/contentDigest/trust | `ContextSource` | `SourceCitationDto` | Core Impl; serialized by the `:app` read BFF as `SourceCitation` | `authoritativeStorageV1` | #30 / #43 |
| verification (`UNVERIFIED/VERIFIED/STALE/INVALID`) | `ContextSource.effectiveVerificationAt(clock)` | `SourceCitation.verification` | Core Impl; expiry downgrades to STALE on read | verified display requires `verifiedGitHubSourceV1` | #30 / #33 / #43 |
| verifiedAt / expiresAt | `VerificationEvidence` | proposed `verifiedAtEpochMillis`, `expiresAtEpochMillis` (**not in `SourceCitation` today**) | Gap: public-safe fields must be added before #43 renders them | `verifiedGitHubSourceV1` | #33 / #43 |
| UNKNOWN / UNAVAILABLE presentation states | attestor/provider result | UI presentation state (server must report; never derived from absence) | Core verification outcome includes `Unavailable`/`OutcomeUnknown`, not persisted as `VerificationState` | — | #32 / #43 |
| Provider / Grant validity | external provider + grant state | phase-2 fields | Blocked (#32/#35/#37/#39) | `verifiedGitHubSourceV1` | #32 / #35 / #37 / #39 |
| Re-verify action | `SourceVerificationService` CAS | `POST .../sources/{id}/reverify` (Designed) | Test-only engine; no route | requires production evidence of verifier + grant fencing | #32 / #39 |
| Deep links to GitHub/exkes | source URI | `uri` (query/fragment/userinfo already rejected by `SourceReferencePolicy`) | Core URI validation Impl | — | #30 / #43 |

### 3.5 Relations (`/console/relations` + Context Inspector, #46)

| Display | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Typed edges (`depends_on`, `supersedes`, `conflicts_with`, `related_to`, `part_of`, `derived_from`, `implements`, `affects`) | `KnowledgeGraph` (in-memory) → future persisted `ContextAggregate.relations` | `RelationDto { fromId, toId, type }` | Blocked: not persisted, no digest (`recl.mutation.v5`), no read API | relation persistence + `authoritativeStorageV1` | #46 / docs/ontology.md §6 |
| Authorized graph/list | per-endpoint `ContextReader` authorization | same | Designed; unauthorized endpoints must be omitted | same as Direct Get | #46 |
| Accessible list alternative | same data as graph | same | Designed (list is default) | — | #46 (a11y) |

### 3.6 Pinned preview (`/console/pinned`, #45)

| Display | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Candidate Contexts, deterministic order | authoritative enumeration + per-ID re-read | `PinnedPreviewDto.contexts: [ContextDetailDto]` | Test-only `GET /contexts/pinned` in `:api-rest` | `pinnedContextsV1` + `consistentPinnedEnumerationV1` | #26 / #45 |
| usedTokens / limited | `ContextTokenCounter` (exact renderer) | `usedTokens: int`, `limited: bool` | Test-only deterministic counter; no real tokenizer | tokenizer capability | #26 / #45 |
| Exclusion reasons | server selection result | `excluded: [{ contextId, reason }]` (authorized viewers only) | Designed | same as selection | #45 |
| Enumeration errors | `Complete/Unavailable/TooLarge/Unsupported` | `PINNED_UNSUPPORTED` / `PINNED_TOO_LARGE` / `PINNED_UNAVAILABLE` | Test-only | `consistentPinnedEnumerationV1` | #14 / #26 |

### 3.7 History / Lifecycle (`/console/contexts`, #44)

| Display | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Revision history diff | authoritative revision history API | `HistoryEntryDto` (Designed) | **Absent** — `ContextAggregate` keeps only current value + last 32 receipts; Fortis MVCC/history not implemented | history capability + `authoritativeStorageV1` | #9 / #44 |
| Pin/Unpin effect | `mutationV1` + selection rules | mutation DTO | Test-only core | `mutationV1` ENABLED | #16 / #26 / #44 |
| Supersede partial state | two-key lifecycle | `SupersedeStateDto` | Designed; atomic batch blocked on Fortis #44 | mutation capability | #9 / #44 / Fortis #44 |
| Delete stages (requested → tombstone → Qdrant delete → GC) | aggregate `deleted` + index reconciliation | `DeleteStateDto` | Test-only | mutation capability | #16 / #44 |

### 3.8 Operations (`/console/operations`, #46)

| Display | Source of truth | DTO | Backend status | Gate | Issue |
| --- | --- | --- | --- | --- | --- |
| Fortis capability/quorum | `CapabilityGate` + storage health | `CapabilityStatusDto` (`GET /api/v1/capabilities`) | **Impl** capability status BFF + Operations `Capability status` list; real Fortis quorum/health probe absent (Unsupported) | storage capability | #65 / #14 |
| Qdrant index freshness / reconciler | reconciler state | `IndexHealthDto` | Test-only reconciler; no Qdrant adapter | index capability | #5 / #10 |
| UNKNOWN mutation receipts | operation receipts / lookup | `UnknownOperationDto` | Core receipts Impl; result lookup endpoint absent | `durableDispatchReceiptV1` / `mutationV1` | #16 / #61 / #46 |
| Minimal audit | server audit log | `AuditEntryDto` (no raw context/secret) | Not implemented | audit capability | #46 |
| Manual reindex/retry/verify/purge | admin action | — | **Not offered** until verified authority | per-action capability | #46 |

## 4. Console BFF DTO contract (proposed, minimal)

The console talks only to the recl BFF under a single public `/api/v1` prefix. The
existing `:api-rest` test-only slice documents its JSON in
[rest-context-api.md](rest-context-api.md); this section is the console-facing read
contract proposed for #42–#46 and the missing P1 API wiring.

### 4.1 Response DTOs

```jsonc
// ContextDetailDto — Direct Get / Search result / Pinned item (semantic fields only)
{
  "id": "<uuid7>",
  "kind": "decision|architecture|constraint|task|finding|reference|preference",
  "status": "proposed|confirmed|superseded|archived",
  "title": "…", "summary": "…", "content": "…",
  "scopes": ["project:recl"],                 // sorted; classification only, never a grant
  "contentRevision": 7,
  "sensitivity": "public|internal|confidential",   // "restricted" is never stored
  "validFromEpochMillis": null, "validUntilEpochMillis": null,
  "sources": [ /* SourceCitationDto */ ],
  "pinned": false,                             // proposed extension; not in ContextSnapshot today
  "index": { "indexedContentRevision": 5 }     // proposed; nullable; never conflated with contentRevision
}

// SourceCitationDto — public view; internal attestation is never serialized
{
  "sourceId": "s1",
  "type": "github_commit|github_pr|github_issue|file|exkes_artifact|exkes_log|fusha_task|user_message|url",
  "uri": "https://github.com/owner/repo/commit/<40-hex>",
  "locator": null,
  "retrievedAtEpochMillis": 1766300000000,
  "contentDigest": "sha256:<64-hex>",
  "trust": "user_stated|primary_source|agent_observed|agent_inferred",
  "verification": "unverified|verified|stale|invalid",
  "verifiedAtEpochMillis": null,               // proposed public-safe addition (#43 may need it)
  "expiresAtEpochMillis": null                 // proposed public-safe addition
}

// PinnedPreviewDto
{ "contexts": [ /* ContextDetailDto */ ], "usedTokens": 1532, "limited": false,
  "excluded": [ { "contextId": "<uuid7>", "reason": "expired|archived|confidential|source_unverified|grant_revoked" } ] }

// CapabilityStatusDto (GET /api/v1/capabilities — implemented)
{ "capabilities": [ { "name": "searchIndexV1", "status": "enabled|disabled|unsupported|unavailable",
                      "owner": ":index/:core", "provider": "Qdrant",
                      "dependencyIssues": ["recl#5", "recl#6", "recl#10"],
                      "minimalSupportedVersion": "1.0.0" } ] }

// ErrorEnvelope (all endpoints)
{ "error": "<CODE>", "message": "human-readable", "currentContentRevision": 7 /* 409 REVISION_CONFLICT only */ }
```

**Never serialized to the console:** `tenantId`, `ownerId`, `storageRevision`,
`indexAction`, `operationReceipts`, `VerificationEvidence` (provider identity,
audience, attestation ID, grant fence), credentials/access tokens, presigned URLs,
raw prompt text, internal audit payloads. Unauthorized Context existence is omitted
rather than represented by an error object.

Unknown enum values received by the console are treated as an error/`Unsupported`
card, never coerced into a known value.

### 4.2 Error codes and HTTP mapping

Reuse [rest-context-api.md](rest-context-api.md) codes.

| HTTP | `error` | Console behavior | Issue |
| --- | --- | --- | --- |
| 400 | `INVALID_JSON`, `INVALID_FIELD`, `INVALID_ID` | `Invalid request` card with detail | #41 |
| 401 | `UNAUTHENTICATED` | Clear session; `Sign in required`; no auto-retry | #41 |
| 403 | `FORBIDDEN` (mutation/re-verify only) | Action denied; re-check session/permissions | #44 |
| 404 | `NOT_FOUND` (missing, other tenant/owner, tombstoned) | Identical `Not found` card | #41 |
| 405 | `METHOD_NOT_ALLOWED` | Programmer error state; no retry | — |
| 409 | `CONTEXT_ID_CONFLICT`, `REVISION_CONFLICT`, `REQUEST_ID_REUSED` | Conflict card; diff for `REVISION_CONFLICT`; never force-overwrite | #44 |
| 413 | `PAYLOAD_TOO_LARGE` | Show limit; no silent truncation | #44 |
| 422 | `REJECTED_BY_POLICY` | Explain which policy rejected (e.g. `restricted`) | #44 |
| 503 | `OUTCOME_UNKNOWN` | Preserve requestId+payload; `Outcome unknown`; no blind retry | #44 |
| 503 | `PINNED_UNSUPPORTED`, `PINNED_TOO_LARGE`, `PINNED_UNAVAILABLE` | `Unsupported` / `Too large` / `Unavailable`; never a partial list | #45 |
| 503 | `UNAVAILABLE` | `Unavailable`; no stale copy | #41 |
| 500 | `INTERNAL_ERROR` | Generic error; no internal details | — |
| — (proposed) | `SEARCH_UNSUPPORTED`, `INDEX_DEGRADED`, `SEARCH_UNAVAILABLE` | Search-specific banner (`exactFallback` only if server says so) | #42 |

All read responses are `Cache-Control: no-store`.

## 5. State / policy matrix

Negative and boundary cases the UI must get right. "Authority" is where the server
decision comes from; the UI never re-derives authorization.

| Area | Condition | Authority | Required UI behavior | Must not happen | Issue |
| --- | --- | --- | --- | --- | --- |
| Auth | Missing/expired/invalid token | `OidcTokenAuthenticator` / `SessionAuthenticator` → 401 | Clear token, show `Sign in required`; keep input | Retry with stale token; display cached data | #41 |
| AuthZ | Other tenant/owner, missing, tombstoned | `ContextReader` → `NotFound` (all identical) | Identical `Not found` card | Existence leak (403 vs 404 difference, different text) | #24 / #41 |
| AuthZ | Grant revoked mid-session | server 403/404 | Action denied; no reuse of earlier confirmation | Reusing stale permission confirmation | #44 |
| Lifecycle | Tombstone requested vs committed vs index-deleted vs GC | aggregate + reconciler stages | Separate rows per stage (P3) | Showing delete complete at request time | #44 |
| Sensitivity | `CONFIDENTIAL` Direct Get by owner | `ContextReader` allows explicit read | Show sensitivity label; readable via Direct Get | Appearing in Pinned auto-injection preview | #28 / #45 |
| Sensitivity | `RESTRICTED` body | `ContextAggregate`/gateway reject | No save path; `422` explanation | Persisting or echoing body | #28 / #44 |
| Validity | Expired / not-yet-valid | `isValidAt(clock)` | Explicit Direct Get shows historical record with bounds; Pinned shows `excluded: expired` (authorized viewers only) | Presenting expired Context as current eligible | #28 / #45 |
| Sources | `USER_STATED` or `AGENT_INFERRED` + `UNVERIFIED` | `ContextSource.verification` | Show `UNVERIFIED`; block confirm explanation | Rendering as `VERIFIED` or "primary source proof" | #30 / #43 |
| Sources | Evidence expires | `effectiveVerificationAt(clock)` → `STALE` on read | Show `STALE`; Pinned excludes | Keeping `VERIFIED` after expiry | #33 / #43 |
| Sources | Attestor says `Invalid` | `SourceVerificationService` | Show `INVALID`; confirmed→proposed demotion visible | Showing confirmed state after demotion | #33 / #43 |
| Sources | Provider timeout/error/unknown outcome | attestor result `Unavailable`/`OutcomeUnknown` | Show `UNKNOWN`/`UNAVAILABLE` for the section/source | Assuming `VERIFIED` or silently hiding the source | #32 / #43 |
| Search | Stale Qdrant point (old revision/tombstone/ACL) | authoritative re-read | Drop candidate before display | Leaking deleted/re-authorized-out content | #42 |
| Search | Qdrant down / degraded | server capability/health | `DEGRADED`/`UNSUPPORTED`; exact fallback only if server reports it | Reusing previous search candidates | #42 |
| Search | Index lag (`indexed < content`) | projection state | Show freshness/lag separately from `contentRevision` | Claiming complete current results | #42 |
| Search | No matches vs lagging index | server response | Distinct empty states | Treating lag as "no matches" | #42 |
| Query | Sensitive query text | client | Query kept in memory/components only | Query in URL, history, analytics, logs | #42 |
| Pinned | Enumeration unsupported / too large / unavailable | `PinnedContextReader` | `Unsupported` / `Too large` / `Unavailable` with no list | Partial list mislabeled complete | #26 / #45 |
| Pinned | Budget/count cut | `usedTokens`, `limited` | Show `limited: true` and reasons | Claiming exhaustive preview | #26 / #45 |
| Pinned | Excluded unauthorized Context | server omission | Nothing rendered | Leaking ID/count/body via exclusion reason | #45 |
| Relations | Unauthorized endpoint | server omission | Omit node/edge entirely | Placeholder node or edge count leaking existence | #46 |
| Mutation | Revision conflict | core CAS → 409 | Show old/new diff; re-read; selective re-edit | Force overwrite | #44 |
| Mutation | Same `requestId`, different payload | digest check → 409 | Conflict card | Silent new requestId | #44 |
| Mutation | Response lost / timeout after write | core → `OUTCOME_UNKNOWN` | Preserve requestId+payload; status "unknown"; same-request retry only after authoritative check | Blind retry, new requestId, "applied"/"not applied" claim | #16 / #44 |
| Mutation | Grant/ACL/sensitivity/source changed since form load | server re-authorization | Reject stale submit and refresh | Reusing old confirmation/save permission | #44 |
| Supersede | Two-key intermediate state | ontology/lifecycle | Show `SUPERSEDE PARTIAL` until atomic proof | Claiming replacement complete | #9 / #44 |
| Storage | Fortis quorum loss / unavailable | `CapabilityGate` / storage result → 503 | `Unavailable`; Direct Get/Search/Pinned fail-closed | Showing stale authoritative data | #14 / #65 |
| Unknown | Missing metrics/health API | capability/BFF absence | `Unsupported` / `No data` | Rendering `healthy` or `0` | #46 |
| Capability | Gate `DISABLED`/`UNSUPPORTED` | `CapabilityGate` | `Unsupported` panel | Rendering fake demo data | #41 / #65 |
| Content | Untrusted source text/markdown | renderer | Escape as text; no HTML injection; no automatic remote fetch | XSS or fetching external resources | #43 |
| Response | Malformed JSON / unknown enum | client parser | Error/`Unsupported` card | Guessing values (e.g. treating sensitivity as public) | #41+ |

## 6. Negative UI test definitions

These are the UI test definitions required by #40's acceptance (tenant/scope/ACL,
sensitivity, validity, tombstone, unverified source negatives and state distinctions).
`Impl` marks tests already in the repo (Playwright `e2e/` or Karma `console/src/jsTest/`);
`Planned` marks tests to add with the corresponding issue.

| ID | Screen | Setup | Expected | Status |
| --- | --- | --- | --- | --- |
| A11Y-01 | all panels | axe-core WCAG 2 A/AA, desktop + mobile | zero critical/serious violations | **Impl** (`e2e/tests/a11y.spec.ts`) |
| A11Y-02 | all panels | keyboard tab | skip link is first stop, focus moves to `role=main`; nav reachable | **Impl** |
| A11Y-03 | all panels | structure | single `h1`, navigation/main landmarks, `aria-current="page"` | **Impl** |
| STATE-01 | Home | OIDC unset | `Sign-in unavailable`, no token input, no fake login button | **Impl** (`console.spec.ts`) |
| STATE-02 | panels | deep-link reload | direct reload renders panel (SPA fallback 200) | **Impl** |
| STATE-03 | unsupported panels | open panel | `Unsupported` shown, zero table rows / fabricated values | **Impl** |
| AUTH-01 | Contexts | no bearer token | `Sign in required`; no context data | Planned (#41 API wiring) |
| AUTH-02 | Contexts | other owner / other tenant / missing / tombstoned | identical `Not found` card for all four (text/DOM equality) | Planned |
| SRC-01 | Context detail | `USER_STATED` + `UNVERIFIED` source | rendered `UNVERIFIED`, never `VERIFIED`; no client-side verify button | Planned (#43) |
| SRC-02 | Context detail | expired evidence | rendered `STALE`; excluded from Pinned preview | Planned (#43/#45) |
| SRC-03 | Sources | provider timeout | `UNAVAILABLE`/`UNKNOWN` for that source; no implicit `VERIFIED` | Planned (#43) |
| SRC-04 | Sources | text with HTML/scripts | rendered inert (no execution, no auto remote fetch) | Planned (#43) |
| PIN-01 | Pinned | `CONFIDENTIAL` context in tenant | absent from preview candidates and not in visible exclusions | Planned (#45) |
| PIN-02 | Pinned | excluded context owned by another principal | no ID/count/reason leak | Planned (#45) |
| PIN-03 | Pinned | scan/tokenizer capability absent | `Unsupported`, no estimated token budget shown as real | Planned (#45) |
| PIN-04 | Pinned | budget exceeded | `limited: true` + usedTokens visible; not labelled exhaustive | Planned (#45) |
| SRCH-01 | Search | stale Qdrant point (old revision / deleted / ACL removed) | candidate dropped after authoritative re-read | Planned (#42) |
| SRCH-02 | Search | Qdrant down after previous results | degraded/unsupported; previous candidates not reused | Planned (#42) |
| SRCH-03 | Search | index lag vs true no-match | distinct states (lag indicator vs empty) | Planned (#42) |
| SRCH-04 | Search | query entered | query absent from URL/history/analytics | Planned (#42) |
| MUT-01 | Edit | concurrent revision change → 409 | diff shown; save blocked until re-read; no overwrite button | Planned (#44) |
| MUT-02 | Edit/Delete | `503 OUTCOME_UNKNOWN` | shows unknown; requestId/payload retained; no blind retry or new requestId | Planned (#44) |
| MUT-03 | Edit | `restricted` sensitivity | rejected with explanation; body never persisted or echoed | Planned (#44) |
| MUT-04 | Edit | grant revoked after form load | submit rejected; no reuse of prior confirmation | Planned (#44) |
| REL-01 | Relations | unauthorized endpoint | node/edge absent; graph and list match | Planned (#46) |
| OPS-01 | Operations | health API absent | `Unsupported`/`No data`; never `healthy` or `0` | Planned (#46) |
| OPS-02 | Operations | UNKNOWN mutation | read-only status; no retry/success button without capability | Planned (#46) |
| OPS-03 | Operations | Qdrant degraded, Fortis healthy | Direct Get still works; search marked degraded; no stale reuse | Planned (#42/#46) |
| RESP-01 | all panels | malformed JSON / unknown enum | error/`Unsupported` card; no guessed values | Planned (#41 API wiring) |

## 7. Read-only first and dependency map

- **P1 (#41)**: shell, OIDC PKCE, Direct Get explorer (frontend + state cards),
  Unsupported panels, Karma + Playwright + axe a11y — **implemented** (production
  BFF wiring still blocked by auth/storage gates).
- **P2 (#42, #43, #45)**: search, provenance inspector, Pinned preview — require
  public BFF read APIs + capability evidence; remain `Unsupported` until then.
- **P3 (#44)**: mutation UI — requires `mutationV1` ENABLED, production auth,
  durable receipts, Fortis CAS/AtomicBatch, and replay-safe result lookup.
- **P4 (#46)**: relations graph, operations/audit, cross-repo deep links — requires
  relation persistence (`recl.mutation.v5`), index health/audit APIs, and
  cross-repo evidence.
- **External / blocking**: Fortis #33/#34 (SDK/auth), Fortis #44 (atomic batch),
  Fortis #45 (revision-pinned scan), Kivra #77/#87/#91 (grant/UNKNOWN semantics),
  Kivra #37/#76 (Pinned contract/UI), exkes #11/#44 (immutable artifact evidence),
  admin-panel #253 (SSO/deep link), platform #22 (staging/main console GitOps),
  recl #65 (capability gate + evidence matrix).

Nothing in this design permits the frontend to read Fortis/Qdrant/GitHub/exkes
directly, to promote verification state, or to bypass server-side authorization.
