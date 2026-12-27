# Memory Console — UI design, wireframes, and state flows (recl #40 P0)

> Status: **design baseline for the P1–P4 console issues**, written after the P1 shell
> (#41) and before the P2–P4 panels (#42–#46). Where a panel is not backed by an
> enabled capability it stays **Unsupported** (see
> [console-capability-matrix.md](console-capability-matrix.md)). Frontend technology is
> settled in [ADR 0001](adr/0001-console-frontend.md).
>
> Related: recl #40 (parent), #41 (P1 shell/Direct Get), #42 (search), #43 (provenance),
> #44 (mutation/lifecycle), #45 (pinned preview), #46 (relations/operations),
> #47–#52 (earlier consolidated UI issues).

## 1. Information architecture and navigation

The sidebar is fixed and lists the panels in task order:

| Nav item | Route | What a human comes here to do | Primary issue |
| --- | --- | --- | --- |
| Overview | `/console/` | See authoritative counts, verification backlog, index lag, UNKNOWN mutations | #40 / #46 |
| Search | `/console/search` | Find candidate Contexts, then re-verify against the authoritative store | #42 |
| Contexts | `/console/contexts` | Direct Get by Context ID; detail inspector with sources, relations, history | #41 / #43 / #44 / #46 |
| Sources | `/console/sources` | Standalone provenance/verification inspector across Contexts | #43 |
| Relations | `/console/relations` | Graph and accessible list of typed relations between authorized Contexts | #46 |
| Pinned | `/console/pinned` | Preview automatic-injection candidates, budget and exclusion reasons | #45 |
| Operations | `/console/operations` | Authoritative-store health, derived-index status, UNKNOWN operations, audit | #46 |

Rules that apply to every panel:

- **Server is the only source of truth.** The console never reads Fortis, Qdrant,
  GitHub, exkes, or fusha directly; it calls the recl BFF (see
  [console-capability-matrix.md](console-capability-matrix.md) §4).
- **Scope selectors are discovery filters, never grants.** Principal, tenant, owner,
  and repository grants come from the verified server-side session.
- **No fabricated data.** Missing capability means an explicit `Unsupported` /
  `Unavailable` / `No data` state, never zeros, placeholder rows, or cached lists.
- **Status is text + icon, never color alone.** Every failure card has a title and a
  hint; the color is supplementary.
- **Deep links stay token-free.** Context detail is keyed by Context ID only
  (`/console/contexts?contextId=<uuid7>` or `/console/contexts/<uuid7>` when the
  public route lands). Tokens, presigned URLs, source query strings, and raw prompt
  text never appear in URLs or browser history.

## 2. Layout

### Desktop — three-pane where the task needs it

```text
+----------------------------------------------------------------------------------+
| Skip to main content                                                             |
+----------------+-------------------------------------------------+---------------+
| recl Memory    | H1  Panel title                                | Inspector     |
| Console        |                                                 | (optional)    |
|                |   toolbar / filters / query input               | Sources       |
| Overview       |   +-----------------------------------------+   | Relations     |
| Search         |   | result list / context content / table   |   | Evidence      |
| Contexts       |   |                                         |   | History       |
| Sources        |   |                                         |   | CAS / Index   |
| Relations      |   +-----------------------------------------+   |               |
| Pinned         |   pagination / budget footer                    |               |
| Operations     |                                                 |               |
|                |                                                 |               |
| AuthControls   |                                                 |               |
+----------------+-------------------------------------------------+---------------+
```

- Left column: navigation + auth state (`Sign in` / `Sign out` / `Sign-in unavailable`).
- Middle: the panel result region.
- Right: contextual Inspector, opened for a selected Context. On smaller desktop
  widths it collapses below the main content instead of overlaying it.

### Mobile — read-only, single column

```text
+----------------------------------+
| recl Memory Console   [menu]     |
| Skip to main content             |
+----------------------------------+
| H1 panel title                   |
| summary / count / state banner   |
| [ primary read-only input ]      |
| result card                      |
|   sources / provenance (collapsed)
|   relations (list only)          |
+----------------------------------+
```

- One column; below 640px the sidebar stacks above the main content as a compact
  two-column navigation region (implemented in `AppShell` via `rememberNarrowViewport`),
  and controls such as the Contexts input/Get button stack vertically so both stay
  tappable.
- Tables become definition lists or cards; no horizontal scrolling for essential data.
- **Destructive/mutation controls are not shown on mobile unless #44's capability
  gates pass**; reading, provenance inspection, and source deep links remain.
- Touch targets >= 44 px; focus order follows visual order.

## 3. Wireframes by panel

### 3.1 Shell and authentication

```text
Sign-in states (sidebar AuthControls):
  [no OIDC config]  Sign-in unavailable              (amber text, no button)
  [configured]       Not signed in  [Sign in]         (Authorization Code + PKCE)
  [signed in]        Signed in      [Sign out]        (short-lived access token)
  [token expired]    Not signed in — session expired; re-authenticate   (auto-cleared)
```

- The callback lives at `/console/callback`; it validates `state`, exchanges the code
  with the PKCE verifier, stores only the short-lived access token, and never puts
  tokens in the URL after the exchange.
- A 401 from any panel clears the session state and shows `Sign in required`; it never
  retries automatically with stale credentials.

### 3.2 Overview (`/console/`, #40/#46)

```text
H1 Overview
+-------------------------------------------------------------------+
| Unsupported                                                        |
| Context counts, verification backlog, pinned count, index lag,    |
| UNKNOWN mutations and provider health arrive when the corresponding|
| capabilities are enabled. No placeholder numbers are rendered.     |
+-------------------------------------------------------------------+
```

When enabled, each tile must show its **source and freshness**:

```text
Authoritative store     Fortis  ENABLED    last checked 12:00:04Z
Index (Qdrant)          Qdrant  DEGRADED   lag 42 contexts (indexed < content)
UNKNOWN mutations       3 in lookback window      [inspect ->]
Needs verification      7 Contexts with UNVERIFIED sources
Pinned candidates       5 eligible / 2 excluded (budget) for selected scope
```

### 3.3 Search (`/console/search`, #42)

```text
H1 Search
Query: [ keyword or semantic query.................. ] [ Search ]
Filters: Type [v] Status [v] Sensitivity [v] Validity [v]
         Source verification [v] Scope [ project/repo/module/branch/task/topic ]
         Sort [v]  Limit [v]
Banner when degraded:
  ! Semantic search unavailable (Qdrant degraded) — exact search only, or Unsupported
Results (page 2, 50 shown):
  [kind] title                         status · sensitivity · valid until
  summary
  contentRevision 7 · indexed revision 5 (STALE projection) · sources 2/3 verified
  -> Direct Get (same Context, authoritative re-read)
```

- Results are **search candidates only**: before display, each candidate is re-read
  from the authoritative store and re-authorized (#42 acceptance). Stale Qdrant points
  that fail the re-read are dropped, not shown greyed-out.
- "No matches" and "index lagging / partial results" are distinguished; a degraded
  index never claims completeness.
- Index lag and partial-result indicators are shown separately from authorization
  facets; unauthorized contexts never contribute to counts or tags.
- Search query strings are not persisted in URLs, analytics, or logs.

### 3.4 Contexts / Direct Get (`/console/contexts`, #41)

```text
H1 Contexts
Direct Get reads the authoritative store through the public REST API.
Enumeration stays Unsupported until the revision-pinned scan capability is enabled.

[Not signed in — ...]                                     (when no token)
contextId (UUIDv7) [........................] [ Get ]

--- Found -------------------------------------------------------------
id                        019a...          status      confirmed
kind                      decision         sensitivity internal
title                     ...
summary                   ...
scopes                    project:recl
contentRevision           2                (indexed revision shown only if read model exposes it)
validity                  from ... / until ...
content                   ...

--- Sources (Inspector) [when sources capability is readable] ------
sourceId  type          trust           verification   digest / verifiedAt / expiresAt
s1        GITHUB_COMMIT PRIMARY_SOURCE  VERIFIED       sha256:...  verified 12:00Z, expires 24:00Z
s2        GITHUB_PR     USER_STATED     UNVERIFIED     —           (never shown as verified)

--- Relations (list; graph arrives with #46) -------------------------
depends_on -> 019b...   (only authorized linked Contexts; otherwise omitted silently)

--- History / Lifecycle (#44, after capability gates) ----------------
contentRevision history, pin/supersede/tombstone stages as separate rows.
```

State cards for Direct Get:

| Outcome | Card |
| --- | --- |
| no token / 401 | `Sign in required` + hint; input kept, no auto-retry |
| 404 (missing, other tenant/owner, tombstoned) | `Not found` — same body for all three |
| 503 (storage unavailable) | `Unavailable` — no stale copy shown |
| 400 (bad UUID / malformed response) | `Invalid request` with detail |
| capability off | `Search / Relations / Pinned` sub-sections render `Unsupported` |

### 3.5 Sources / Provenance (`/console/sources`, #43)

```text
H1 Sources / Provenance
[ filter: Provider | SourceType | Trust | VerificationState ]
Unsupported until trusted server-side attestation exists.

Source list (when enabled):
  sourceId  Provider        Type          Trust       Efficient state
  s1        GitHub          COMMIT        PRIMARY     VERIFIED  verifiedAt/expiresAt/digest
  s2        GitHub          PR            USER_STATED UNVERIFIED
  s3        exkes           ARTIFACT      AGENT_OBS   STALE (expired proof)
  s4        manual          URL           USER_STATED INVALID
  s5        —               —             —           UNKNOWN / UNAVAILABLE (provider error)
```

Rules:

- `UNVERIFIED`, `VERIFIED`, `STALE`, `INVALID`, `UNKNOWN`, `UNAVAILABLE` are distinct
  labels. `USER_STATED` or `AGENT_INFERRED` alone is **never** rendered as VERIFIED.
- Only server-side attestation promotes to VERIFIED. There is **no** button to mark a
  source verified manually; re-verify appears only after #32/#35/#37/#39 capabilities
  pass and reuses grant epoch + CAS fencing.
- Mutable references (GitHub issue/PR/branch) are visually distinct from immutable
  commits/artifacts.
- Deep links to GitHub/exkes omit tokens and presigned URLs; providers re-authorize on
  their side. Sensitive query/fragment, raw payloads, and attestation credentials are
  never rendered.
- Source text/markdown is untrusted: rendered as text (no raw HTML injection, no
  auto-fetched remote resources).

### 3.6 Relations (`/console/relations`, #46)

```text
H1 Relations
Unsupported until relation reads are exposed with Direct-Get-equivalent authz.

When enabled:
[ Graph view ] [ List view (default; accessible) ]
List:
  from                       type          to
  019a... (decision, title)  depends_on -> 019b... (task, title)
  ...
```

- Typed edges: `depends_on`, `supersedes`, `conflicts_with`, `related_to`, `part_of`,
  `derived_from`, `implements`, `affects` (core ontology).
- Only authorized Contexts appear. Unauthorized endpoints are omitted entirely — no
  placeholder nodes, counts, or "hidden node" edges.
- The list view is the accessible default; the graph view must mirror the same
  authorized data and support keyboard traversal.
- Relation editing belongs to #44, not this panel.

### 3.7 Pinned Preview (`/console/pinned`, #45)

```text
H1 Pinned preview
Unsupported until the revision-pinned enumeration and tokenizer capabilities exist.

When enabled:
Principal / Scope: [ project:recl ]   Budget: 2000 tokens   Count: 8 / 10
Used: 1532 tokens (exact renderer tokenizer rev X)   limited: false
Contexts (ordered by id):
  019a... confirmed  internal  valid          VERIFIED  used 220 tokens  [inspect]
  019b... CONFIRMED? ...
Excluded (only for contexts the viewer is authorized to see):
  019c... archived       — excluded: status archived
  019d... out of validity — excluded: expired at ...
  019e... CONFIDENTIAL   — excluded: automatic injection policy
  019f... sources        — excluded: 1 source UNVERIFIED
```

- The pinned list never uses Qdrant as a source of truth; it is a server-side
  authoritative enumeration with per-ID re-read.
- Without a proven tokenizer and complete scan, the panel shows **Unsupported**, not
  an estimated budget presented as real.
- Exclusions for contexts the viewer cannot see are not listed (their ID/body/content
  never leaks through an exclusion reason).
- Preview is read-only; pin edits go through #44.

### 3.8 History & Lifecycle (inside Contexts, #44)

```text
History
  contentRevision 2 — 2026-12-21 04:00Z — title/summary changed (diff view)
  contentRevision 1 — 2026-12-20 21:00Z — created (proposed)
Supersede chain:
  019a... -> 019b...  [SUPERSEDE PARTIAL: target still confirmed; atomic batch unavailable]
Delete:
  requested (requestId ...)  ->  tombstone committed (confirmed via authoritative read)
  ->  Qdrant projection delete reconciled  ->  GC complete
```

- Each lifecycle stage is shown independently; a requested delete is not shown as
  committed, and a tombstone is not shown as index-deleted until reconciled.
- Revision history renders only what authoritative storage exposes; if the Fortis
  MVCC/history API is absent, history is `Unsupported` rather than reconstructed.
- Supersede shows its non-atomic intermediate state honestly until an approved atomic
  batch or receipt proves completion.

### 3.9 Operations (`/console/operations`, #46)

```text
H1 Operations
--- Capability status (implemented when signed in) --------------------
Fail-closed status from the server capability gate.
authoritativeStorageV1: disabled   owner ... provider Fortis
searchIndexV1: disabled            owner :index/:core provider Qdrant
... (one row per ProductionCapability)

--- Provider health / index / audit (Unsupported) ----------------------
Authoritative-store health, index lag, UNKNOWN mutations and audit stay Unsupported.

When enabled:
Fortis authoritative store   ENABLED / UNAVAILABLE   quorum, last read/write check
Qdrant derived index         DEGRADED (lag)           indexed < content counts
Reconciler worker            last reconcile, retries, status
UNKNOWN mutations            requestId, contextId, digest, age, lookup status
Audit (minimal)              actor, action, targetId, requestId, time (no raw content)
Tombstone pending            contextId, stage
```

- `UNKNOWN` is not a success or failure; the UI provides the read-only status and no
  "retry" button. Retry/reindex/manual-verify/purge controls appear only when the
  matching backend capability is enabled and require verified authority.
- Fortis quorum loss shows authoritative reads/writes unavailable (fail-closed); a
  Qdrant-only problem keeps Direct Get available and marks search degraded.
- When the read API/metrics are absent the panel is `Unsupported`; missing data is
  never rendered as "healthy" or zero.

## 4. Operation flows

### 4.1 Direct Get (implemented P1)

```text
/console/contexts?contextId=<uuid7> is a context-ID-only deep link: opening it (or reloading)
performs the Direct Get automatically and pre-fills the input. Submitting the input keeps the
URL in sync with history.replaceState; tokens and other parameters never enter the URL.

user enters contextId -> GET /api/v1/contexts/{id} with bearer token
  200  -> render Context card + Sources/Relations sub-panels (or Unsupported)
  401  -> clear session, show Sign in required
  404  -> show Not found (missing / unauthorized / tombstoned are identical)
  503  -> show Unavailable (no cached copy)
  other -> show Invalid request / error detail
```

### 4.2 Search -> Direct Get (P2)

```text
query + filters -> server exact/semantic search -> candidate IDs
  -> per-candidate authoritative re-read + ACL re-check
  -> drop candidates that fail re-read (stale/tombstoned/unauthorized)
  -> render results with authoritative contentRevision and indexed freshness
  -> "Direct Get" opens /console/contexts?contextId=...
```

### 4.3 Mutation flow (P3, disabled until production gates)

```text
edit form -> show diff + expectedContentRevision
  -> POST/PATCH with requestId + expectedContentRevision
     200 -> applied; update view with new contentRevision
     409 REVISION_CONFLICT -> show old/new diff; user re-reads and edits again
     409 REQUEST_ID_REUSED -> show conflict (different payload for same requestId)
     503 OUTCOME_UNKNOWN -> pin the requestId + payload, show "outcome unknown";
                            same requestId may be retried after authoritative check,
                            never a new requestId blindly
     401/403 -> no mutation; re-authenticate
```

### 4.4 Pinned preview flow (P2)

```text
choose scope -> server authoritative enumeration + re-read + token count
  200 -> render selected Contexts, usedTokens, limited, authorized exclusions
  503 PINNED_UNSUPPORTED -> Unsupported
  503 PINNED_TOO_LARGE   -> Unsupported/Too large (no partial list)
  503 PINNED_UNAVAILABLE -> Unavailable (no partial list)
```

## 5. Read-only first and rollout gates

| Phase | Panels / actions | Gate |
| --- | --- | --- |
| P1 (done, #41) | AppShell, OIDC PKCE, Direct Get read-only, honest Unsupported panels | console bundle + E2E + a11y tests |
| P2 (#42, #43, #45) | Search, Sources inspector, Pinned preview | `CapabilityGate` production evidence + public BFF read API |
| P3 (#44) | Edit/Pin/Supersede/Delete/UNKNOWN resolution UI | `mutationV1` ENABLED + production auth + durable receipts + Fortis CAS |
| P4 (#46) | Relations graph, Operations, audit, cross-repo deep links | Relation persistence (`recl.mutation.v5`), index/health/audit APIs, `consolidated` capability evidence |

No mutation, manual verify, forced retry, reindex, or purge control is rendered while
its gate is closed. Visual hiding is a UX measure only; the server enforces the same
boundary.

## 6. Accessibility and keyboard contract (implemented in #41, kept for P2–P4)

- One `h1` per page; panel headings `h2`; landmarks `role=main` and labeled
  `role=navigation`.
- Skip-to-main-content link is the first tab stop and moves focus to the main
  landmark.
- Active nav link carries `aria-current="page"`.
- Keyboard-only operation for search, filters, result selection, and inspector tabs.
- Mobile viewports (390×844) and desktop (1280×800) are both covered by E2E.
- `@axe-core/playwright` WCAG 2 A/AA scan: zero critical/serious violations is
  enforced in CI for every panel and both viewports.
- Status, verification state, and errors are distinguishable without color and
  announced as text.
