# Production Capability Enablement Runbook (recl #65)

> Status: **in effect.** Defines how a production capability is enabled, what CI checks are
> required, how staging is verified, how to roll back, and where the audit trail lives.

Date: 2026-12-19. Inventory source of truth: `core` `ProductionCapability` / `CapabilityGate`
(see [production-capability-gate.md](production-capability-gate.md)).

## 1. Purpose

Enabling a production capability is an Owner-approved, evidence-backed change that can always be
rolled back to a fail-closed state. This runbook keeps that process reproducible and auditable.

## 2. Preconditions (all required)

1. Every item in the capability's "Evidence required" column (production-capability-gate.md §2) is
   collected from the **real provider** — never from the InMemory/test adapter.
2. The evidence is reproducible: the exact test names, environment and commit SHA are recorded.
3. The provider's own blocking issues are closed (e.g. Fortis #33/#34/#45 for storage
   capabilities, Kivra #87/#91 for dispatch capabilities).

## 3. Enablement steps (in order)

| Step | Action | Record where |
|------|--------|--------------|
| 1 | Run the E2E scenarios against the real provider | CI run URL / test report URL |
| 2 | Open a tracking issue; Owner (the capability's `owner` module) approves in a comment | issue URL |
| 3 | Evidence-registration PR: pass `EvidenceSource.PRODUCTION_E2E` for the capability in `CapabilityGate`, with evidence URLs in the PR description | PR URL |
| 4 | Required CI checks pass on that PR (§4) | CI run URL |
| 5 | Staging verification per §5, result recorded | issue comment URL |
| 6 | Merge happens only after steps 1–5; production deploy follows the normal main-merge deploy path | deploy log URL |
| 7 | Update the "Current evidence" column in production-capability-gate.md §2 | doc PR URL |

A capability that skips any step stays DISABLED: `CapabilityGate` is fail-closed and `requireEnabled`
refuses non-ENABLED capabilities, so there is no code path that enables by accident.

## 4. Required CI checks

These checks are required on every PR to `main`, including evidence-registration PRs:

- `test` job — both build paths (embedded Fortis and memory-only) plus the embedded-node required
  check and the distribution SPI check (recl #87).
- `docker` job — the bundled-image path builds with the pinned Fortis.

Additional requirements specific to evidence-registration PRs:

- `:core:test` must pass (it covers the fail-closed gate semantics; recl #93).
- The PR must link the E2E evidence URLs in its description; a PR without links is rejected in
  review even if CI is green.

## 5. Staging verification

1. Deploy the evidence-registration commit to staging via the normal path.
2. Re-run the capability's E2E scenarios against staging (not mocks).
3. Record the outcome (pass/fail, run URL, environment, date) in the tracking issue.
4. Only after a staging pass does the change proceed to production (which happens on main merge).

Single-node runs (for example the embedded single-node checks from recl #87) are **not** HA
evidence and do not substitute for the Fortis 3-voter scenarios tracked in recl #69.

## 6. Rollback

1. Revert the evidence-registration PR (or open a removal PR dropping the capability's
   `EvidenceSource.PRODUCTION_E2E` entry).
2. Merging that revert immediately returns the capability to DISABLED — fail-closed, no config
   flag or redeploy of an older build is needed for the gate itself.
3. Redeploy staging/production from the reverted main to stop serving the capability.
4. Record the incident/reason in the tracking issue with dates and decision.

Rollback is intentionally a normal PR (no force-push, no manual state): the gate is in code and
history stays linear.

## 7. Audit trail

- Evidence lives in recl repository issues/PRs; **URLs are mandatory** in the gate PR description
  and in the "Current evidence" column of production-capability-gate.md.
- GitHub Actions runs are retained for ~90 days; for long-lived evidence, copy the relevant
  summary (job names, result, date, SHA) into the tracking issue.
- The enablement history of a capability is therefore reconstructible from: gate PR → evidence
  issue → CI run URLs → staging verification comment.
