# Cross-domain knowledge ontology

Status: **implemented in `:core` (2026-12-20)** — types, seed taxonomy, validator, relation graph,
and tests. Relations are not persisted yet (§6). Parent motivation: a Context's `kind` says what
*kind of claim* it is, but nothing said which *part of the world* it is about, so 18 production
Contexts spanning infra, games, finance, housing and food could not be grouped, filtered, or
cross-referenced without reading every title.

## 1. Three orthogonal axes + one graph

| Axis | Question | Where it lives | Authority |
| ---- | -------- | -------------- | --------- |
| **kind** | what kind of claim is this? | `ContextKind` (DECISION … PREFERENCE) | already shipped |
| **domain** | which part of the world is this about? | `KnowledgeDomain` via `domain:` scope, else seed inference | declared > inferred |
| **scope** | which relevance filters match? | `scopes` (exact match, never authorization) | caller hint, server-verified auth |
| **relations** | how does this Context connect to others? | `ContextRelation` in `KnowledgeGraph` | ontology rules |

Domains never replace scopes: a scope stays a relevance filter and never grants read/write
(docs/design.md §3, docs/pinned-context.md). The domain is derived classification, and it is
**advisory** — only structurally impossible data is rejected (§7).

## 2. Domain taxonomy

`KnowledgeDomain` (declaration order = deterministic inference tie-break):

| Domain | Meaning | Seed facts |
| ------ | ------- | ---------- |
| `INFRA` | clusters, deployments, storage, upgrades, node health | Nextcloud 34 upgrade, world-data hostPath, worker4 DiskPressure |
| `GAME` | game rules, content, design | 釣りの DSL・非表示設定, Kizuna スキルツリー, リソースパック |
| `AI_ML` | models, inference, ML products | production-llm Qwen3.8, latte-ai flash 検証 |
| `PRODUCT` | features of shipped services | vorelis 文字起こし・議事録検索, Qorynth フェーズ2 |
| `BUSINESS` | plans, pitches, markets | SW犬山 最終ピッチ |
| `PERSONAL` | daily life | ロックビレッジ407, 麻辣火鍋 |
| `FINANCE` | money, billing, contracts | DF ナツジ カード明細 |
| `HOWTO` | tool/platform how-to | macOS 隠しファイル表示 |
| `META` | development of recl itself | recl の永続化本番有効化 |

All nine are reachable from the 18 seed facts (`OntologyFactsTest`), so no domain is speculative.

## 3. Scope taxonomy

`ScopeQualifier.parse` classifies one scope string:

- `domain:<name>` → **DOMAIN**, the only authoritative declaration (case-insensitive name).
- `repo:` / `repository:` → REPOSITORY, `org:` / `organization:` → ORGANIZATION, `project:`,
  `module:`, `branch:`, `task:`, `topic:`, `area:`, `service:` → their kinds.
- the literal `global` → GLOBAL (reserved by PinnedContextReader: widens a pinned query inside
  the authenticated tenant, never across tenants).
- anything else, including unknown prefixes (`projectx:x`) → LEGACY. Unknown prefixes produce a
  WARNING, not an error, because existing clients write them (see `ContextRestApiTest`).
- structurally impossible scopes (`repo:` with an empty value, blank, >256 chars) throw and are
  reported as `MALFORMED_SCOPE` ERROR.

## 4. Seed rules and inference

Authoritative declaration wins; otherwise `DomainClassifier.infer` runs deterministic seed rules:

1. only scopes of the highest tier that has ≥1 recognized token vote
   (`REPOSITORY > ORGANIZATION > SERVICE > TOPIC > AREA > LEGACY`),
2. majority domain inside that tier wins,
3. equal votes fall back to `KnowledgeDomain` declaration order.

The rules (`DomainClassifier.REPOSITORY_RULES` / `TOKEN_RULES`) were extracted from the 18
production Contexts read at https://recl.kigawa.net on 2026-12-20 and are lowercase-keyed by
contract (`OntologyFactsTest`). They are extended by passing extra maps — the seed is not edited
to special-case one Context.

Notable resolutions the rules encode:

- `repo:kigawa-net/recl` + `topic:deploy` + `topic:storage` → **META** (repository tier outranks
  topic tier; the topics are INFRA-flavoured but the Context is about recl).
- `org:OneServerMC` + 2 × `repo:OneServerMC/*` → **GAME** (organization tier has no seed rule and
  falls through to the repository tier).
- `kigawa-net` + `production-llm` + `qwen3.8-27b` + `worker5` → **AI_ML** (legacy majority 2:1).

## 5. Grounding: the 18 production facts

| # | id (short) | kind | status | pinned | sensitivity | scopes | domain | violations |
| - | ---------- | ---- | ------ | ------ | ----------- | ----- | ------ | ---------- |
| 1 | 019b4000 | REFERENCE | PROPOSED | | INTERNAL | food, personal | PERSONAL | — |
| 2 | 01a12f00 | FINDING | PROPOSED | | CONFIDENTIAL | finance | FINANCE | — |
| 3 | 01a23711 | TASK | CONFIRMED | | INTERNAL | repo:kigawa-net/recl, topic:deploy, topic:storage | META | — |
| 4 | 01a2371d | DECISION | CONFIRMED | | INTERNAL | area:fishing, repo:OneServerMC/RpgCore | GAME | — |
| 5 | 01a2371e | FINDING | CONFIRMED | | INTERNAL | repo:life2-project/latte-ai | AI_ML | — |
| 6 | 01a2376d | DECISION | CONFIRMED | | INTERNAL | area:fishing, repo:OneServerMC/RpgCore | GAME | — |
| 7 | 01a23788 | DECISION | CONFIRMED | | INTERNAL | repo:OneServerMC/doc, topic:rpg-design | GAME | — |
| 8 | 01a23790 | DECISION | CONFIRMED | | INTERNAL | org:OneServerMC, 2 × repo:OneServerMC/* | GAME | — |
| 9 | 01a2379c | DECISION | CONFIRMED | | INTERNAL | repo:kigawa-net/kigawa-net-k8s, service:nextcloud | INFRA | — |
| 10 | 01a237cb | TASK | CONFIRMED | | INTERNAL | repo:kigawa-net/vorelis | PRODUCT | — |
| 11 | 01a237ce | DECISION | CONFIRMED | | INTERNAL | repo:kigawa-net/qorynth | PRODUCT | — |
| 12 | 01a237d7 | DECISION | CONFIRMED | ✓ | INTERNAL | repo:kigawa-net/vorelis | PRODUCT | — |
| 13 | 01a294c2 | ARCHITECTURE | PROPOSED | ✓ | INTERNAL | kigawa-net, production-llm, qwen3.8-27b, worker5 | AI_ML | `PINNED_NOT_INJECTABLE` |
| 14 | 01a294c5-rental | DECISION | CONFIRMED | ✓ | INTERNAL | *(none)* | — | `NO_DOMAIN` |
| 15 | 01a294c5-pitch | DECISION | CONFIRMED | | INTERNAL | akiya, pitch, startup-weekend-inuyama | BUSINESS | — |
| 16 | 01a294e7 | REFERENCE | CONFIRMED | ✓ | PUBLIC | development, finder, macos | HOWTO | — |
| 17 | 88b3bce2 | DECISION | CONFIRMED | ✓ | INTERNAL | repo:one/infra | INFRA | — |
| 18 | ff7115d7 | FINDING | CONFIRMED | ✓ | INTERNAL | repo:one/infra | INFRA | — |

Two real defects the ontology surfaced immediately:

- **#14 (妙典賃貸) has no scopes at all** → `NO_DOMAIN`. It cannot be found by any scope filter.
- **#13 (production-llm) is pinned but PROPOSED** → `PINNED_NOT_INJECTABLE`. It is excluded from
  automatic pinned injection (PinnedContextReader requires CONFIRMED), so the pin looks effective
  while injecting nothing.

`OntologyFactsTest` pins this table: a rule change that reclassifies an existing fact fails the
build and must be changed consciously.

## 6. Relations

`RelationType` implements exactly the eight names reserved by docs/design.md §3:
`DEPENDS_ON, SUPERSEDES, CONFLICTS_WITH, RELATED_TO, PART_OF, DERIVED_FROM, IMPLEMENTS, AFFECTS`.

Each type constrains the `ContextKind` pair it may connect (`RelationType.sources` / `targets`),
so relations that cannot express a meaningful claim are rejected instead of stored as noise —
e.g. `REFERENCE implements DECISION` is `RELATION_KIND_MISMATCH`, while the same pair works as
`RELATED_TO` or `DERIVED_FROM`.

`KnowledgeGraph` validates every write:

| Check | Code | Severity |
| ----- | ---- | -------- |
| endpoint not registered (endpoints are tenant-scoped; other tenants are invisible) | `UNKNOWN_ENDPOINT` | ERROR |
| `from == to` | `SELF_RELATION` | ERROR |
| same relation stored twice | `DUPLICATE_RELATION` | ERROR |
| kind pair not permitted by the type | `RELATION_KIND_MISMATCH` | ERROR |
| `supersedes` cycle | `CYCLIC_SUPERSEDE` | ERROR |
| supersede target not marked `SUPERSEDED` | `TARGET_NOT_SUPERSEDED` | WARNING |
| same id registered with a different shape | `DUPLICATE_NODE` | ERROR |

ERROR means the relation is **not** applied; warnings travel with the result.

Supersede is deliberately incomplete: superseding A with B spans two keys and there is no atomic
batch yet (docs/design.md §6), so the graph stores the first half and reports the missing second
half until `update(node.copy(status = SUPERSEDED))` completes it. `validateAll()` re-audits a
loaded graph after bulk loads or status changes.

**Persistence is not wired.** `ContextAggregate` has no relations field, so relations live only in
`KnowledgeGraph` memory. Promoting them to storage requires a mutation digest that covers them
(`recl.mutation.v5`), a storage-adapter field, and REST/MCP exposure — see §8.

## 7. Enforcement

`OntologyValidator` returns `OntologyViolation(code, severity, message)` values, never throws:

- **ERROR** — structural impossibility: `MALFORMED_SCOPE`, `UNKNOWN_DOMAIN`, `CONFLICTING_DOMAINS`.
  `TrustedMutationGateway` rejects these on create (full check) and on update (scope-structure
  check for patched scopes). `NO_DOMAIN` is suppressed when an ERROR already explains the gap.
- **WARNING** — inconsistency worth surfacing, never blocking: `UNKNOWN_SCOPE_PREFIX`,
  `NO_DOMAIN`, `DOMAIN_MISMATCH` (declared vs seed inference), `PINNED_NOT_INJECTABLE`,
  `PINNED_SENSITIVITY_EXCLUDED`.

Blocking a write would strand data that is merely incomplete — 2 of the 18 seed facts already
carry a warning (#13, §5) — so warnings stay advisory by design.

## 8. Follow-ups

1. **Persist relations**: add `relations` to `ContextAggregate`, bump the canonical digest to
   `recl.mutation.v5`, extend storage adapters, and expose relation validation in REST/MCP.
   The two-key supersede stays non-atomic until Fortis offers a batch primitive.
2. **MCP/REST surface**: `domain` as a search facet (Qdrant payload filter, still not a
   permission), plus a violations endpoint so `NO_DOMAIN` / `PINNED_NOT_INJECTABLE` are visible
   instead of only test-asserted.
3. **Seed growth**: every new production domain gets its rule only when a fact demands it; keep
   `OntologyFactsTest` as the regression net and re-read the store when the count changes.
4. **Entity layer** (not started): named entities inside free text (`worker4`, `Nextcloud`,
   `RpgCore`) are currently reachable only through scopes; a `mentions` relation over extracted
   entities is the natural next step once relations persist.
