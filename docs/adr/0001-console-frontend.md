# ADR 0001: Memory Console frontend technology

- Status: Proposed
- Date: 2026-12-21
- Related issues: recl #40 (design), #41 (P1 AppShell), #42–#46

## Context

recl needs a human-facing Web Console (#40): read-only context search/detail,
source provenance, pinned preview, and operations health. Constraints that shape
the choice:

- **recl is a Kotlin/JVM project.** `core` holds the authoritative domain types
  (`ContextAggregate`, `Sensitivity`, `ContextStatus`, `VerificationEvidence`,
  `PromptDestination`, …). The console must not re-declare these types in a
  second language, because drift between server and UI enums/statuses is exactly
  the class of bug this project's fail-closed posture exists to prevent.
- **The app already serves HTTP.** `app` uses the JDK `com.sun.net.httpserver`
  with a hand-written `Dashboard` (server-rendered HTML) and an
  `OidcTokenAuthenticator`. Any frontend must integrate with that server, not
  replace it.
- **The org already runs two Compose-based web UIs:**
  - `admin-panel/site` — Kobweb (`configAsKobwebApplication(moduleName = "admin",
    includeServer = false)`), `kobweb.core` + `kobweb.silk` + `compose.html.core`,
    Ktor client JS, kotlinx-serialization.
  - `kivra/kivra-compose-ui` — Compose Multiplatform UI consumed as a klib by
    `kivra-web`, which produces a `wasmJs` distribution; `kivra-app` copies that
    distribution into `resources/ui/compose` and serves it from its own server.
- No React/TypeScript frontend exists in `kigawa-net` (checked: `admin-panel`,
  `exkes`, `fonsole`, `kivra`). Choosing React would introduce the org's first
  second frontend toolchain, its own lint/test stack, and its own type definitions
  for recl's domain.

## Decision

**Adopt Kotlin + Compose Multiplatform for Web, built with the Kobweb Gradle
plugin, and serve the static distribution from the existing recl app server.**

Concretely:

1. New Gradle module `console/` (Kobweb application, `includeServer = false`),
   using `kobweb.core`, `kobweb.silk`, `compose.html.core`, and
   `kotlinx-serialization-json` — the same dependency set as `admin-panel/site`.
2. Domain/status enums are **shared from `:core`** (JS/Wasm target) instead of
   being re-declared. The UI renders whatever `CapabilityGate` and the context
   contract say; it never invents an `Enabled`/`VERIFIED` state.
3. `console/build` output (static `dist`) is copied into `app` resources during
   `:app:installDist`, and the JDK HttpServer serves it at `/console/*` alongside
   the existing `/dashboard` (kivra's serving pattern).
4. Auth: the console calls the app's existing authenticated endpoints with the
   session/OIDC flow already being introduced for MCP (`OidcTokenAuthenticator`);
   the frontend holds no privileged tokens and never talks to Fortis/Qdrant/
   GitHub directly (#40 rule: Frontend → BFF only).

## Alternatives considered

### React + TypeScript

- **Pros:** largest ecosystem, most hiring pool, first-class accessibility
  tooling.
- **Cons:** a second language and build chain for a Kotlin-only repo; domain
  enums re-declared by hand (drift risk against fail-closed states); no existing
  precedent in `kigawa-net`; two lint/test stacks in one CI.

### Plain Compose Multiplatform for Web (no Kobweb), kivra's klib + wasmJs pattern

- **Pros:** no Kobweb abstraction; closest to `kivra-compose-ui`.
- **Cons:** requires reproducing `kivra-web`'s module layout and distribution
  copy step from scratch; Kobweb's routing/Silk components are then unavailable;
  `admin-panel`'s Kobweb setup is the nearer precedent for a management console.

### Keep server-rendered HTML (status quo `Dashboard`)

- **Pros:** zero build complexity.
- **Cons:** does not scale to search/filters/inspectors/relations; every state
  becomes a template string; no client-side navigation or keyboard UX (#40
  requires deep-link reload, mobile, a11y, dark/light).

## Consequences

- Single language and single domain model across server and console; enum/status
  changes in `core` fail compilation in the console instead of silently drifting.
  **Phase 2:** `:core` is still a JVM-only module, so the first console slice
  declares the minimal read DTOs locally (`ContextView` etc.) instead of
  consuming `core` types. Sharing them requires moving `:core` to KMP
  (JS/Wasm target, with `expect/actual` for `java.security`/`java.io` users such
  as `PromptGrantEpochBinding`) and is tracked as follow-up work; until then the
  console DTOs must stay field-for-field identical to
  `ContextRestApi`'s `ContextSnapshot.toJson()`.
- CI gains one more Gradle module; `deploy.yml`/`installDist` must copy the
  console distribution (small, static).
- Kobweb/Silk become maintained dependencies; their upgrade cadence is tied to
  Kotlin/Compose versions (admin-panel already tracks them).
- The existing `/dashboard` HTML stays until each panel is replaced by console
  routes; no big-bang cutover, and `CapabilityGate` states gate which panels are
  real vs `Unsupported`.
- The console must keep honoring #40's fail-closed rules: no fake data for
  unimplemented APIs (`Unsupported`/`Unavailable` screens), no credential or
  storageRevision leakage in DTOs.
