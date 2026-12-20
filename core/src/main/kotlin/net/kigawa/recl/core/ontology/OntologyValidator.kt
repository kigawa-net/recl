package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.Sensitivity

/**
 * Checks one Context against the ontology. Errors are structural and block the write boundary;
 * warnings record inconsistency with the pinned-injection rules and with seed inference, and
 * never block a write (an existing Context must stay readable and updatable).
 *
 * The warning set is grounded in code, not opinion:
 * - `PINNED_NOT_INJECTABLE` / `PINNED_SENSITIVITY_EXCLUDED` mirror ContextAggregate
 *   .eligibleForAutomaticInjection and PinnedContextReader (CONFIRMED only, PUBLIC/INTERNAL only).
 * - `NO_DOMAIN` / `DOMAIN_MISMATCH` come from DomainClassifier seed rules extracted from the
 *   first 18 production Contexts (docs/ontology.md §4).
 */
class OntologyValidator(private val classifier: DomainClassifier = DomainClassifier()) {

    /** Scope-structure checks only: usable where the aggregate fields are not at hand (patch scopes). */
    fun validateScopes(scopes: Set<String>): List<OntologyViolation> {
        val violations = mutableListOf<OntologyViolation>()
        val declared = mutableSetOf<KnowledgeDomain>()
        for (raw in scopes) {
            val qualifier = try {
                ScopeQualifier.parse(raw)
            } catch (e: IllegalArgumentException) {
                violations += OntologyViolation(
                    OntologyCode.MALFORMED_SCOPE, OntologySeverity.ERROR, e.message ?: "malformed scope: $raw"
                )
                continue
            }
            if (ScopeQualifier.hasUnknownPrefix(raw)) {
                violations += OntologyViolation(
                    OntologyCode.UNKNOWN_SCOPE_PREFIX, OntologySeverity.WARNING,
                    "unrecognized scope prefix, kept as legacy: $raw",
                )
            }
            if (qualifier.kind == ScopeKind.DOMAIN) {
                val domain = KnowledgeDomain.find(qualifier.value)
                if (domain == null) {
                    violations += OntologyViolation(
                        OntologyCode.UNKNOWN_DOMAIN, OntologySeverity.ERROR,
                        "unknown domain '${qualifier.value}' (known: ${KnowledgeDomain.entries.joinToString()})",
                    )
                } else {
                    declared += domain
                }
            }
        }
        if (declared.size > 1) {
            violations += OntologyViolation(
                OntologyCode.CONFLICTING_DOMAINS, OntologySeverity.ERROR,
                "a Context declares more than one domain: ${declared.joinToString()}",
            )
        }
        return violations
    }

    /** Full check: scope structure plus Context-level coherence. */
    fun validate(
        scopes: Set<String>,
        status: ContextStatus,
        pinned: Boolean,
        sensitivity: Sensitivity,
    ): List<OntologyViolation> {
        val violations = validateScopes(scopes).toMutableList()
        val declared = classifier.declared(scopes)
        val inference = classifier.infer(scopes)
        when {
            declared.size > 1 -> Unit // already reported as CONFLICTING_DOMAINS
            declared.size == 1 && inference.primary != null && declared.single() != inference.primary ->
                violations += OntologyViolation(
                    OntologyCode.DOMAIN_MISMATCH, OntologySeverity.WARNING,
                    "declared domain ${declared.single()} but seed rules infer ${inference.primary} " +
                        "from ${inference.tier} scopes",
                )
            declared.isEmpty() && inference.primary == null &&
                violations.none { it.severity == OntologySeverity.ERROR } ->
                // a scope ERROR already explains the gap; do not pile a second domain complaint on it
                violations += OntologyViolation(
                    OntologyCode.NO_DOMAIN, OntologySeverity.WARNING,
                    "no domain: scope and no seed rule matches these scopes",
                )
        }
        if (pinned && status != ContextStatus.CONFIRMED) {
            violations += OntologyViolation(
                OntologyCode.PINNED_NOT_INJECTABLE, OntologySeverity.WARNING,
                "pinned but status=$status: automatic pinned injection requires CONFIRMED",
            )
        }
        if (pinned && sensitivity == Sensitivity.CONFIDENTIAL) {
            violations += OntologyViolation(
                OntologyCode.PINNED_SENSITIVITY_EXCLUDED, OntologySeverity.WARNING,
                "pinned but sensitivity=CONFIDENTIAL: excluded from automatic injection",
            )
        }
        return violations
    }

    fun hasErrors(violations: List<OntologyViolation>): Boolean =
        violations.any { it.severity == OntologySeverity.ERROR }
}
