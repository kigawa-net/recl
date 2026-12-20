package net.kigawa.recl.core.ontology

enum class OntologySeverity {
    /** The Context is structurally invalid: the write boundary rejects it. */
    ERROR,
    /** The Context is stored but inconsistent with the ontology: surface it, never block it. */
    WARNING,
}

enum class OntologyCode {
    // scope / domain structure
    MALFORMED_SCOPE,
    UNKNOWN_SCOPE_PREFIX,
    UNKNOWN_DOMAIN,
    CONFLICTING_DOMAINS,
    NO_DOMAIN,
    DOMAIN_MISMATCH,

    // Context-level coherence with the pinned-injection rules
    PINNED_NOT_INJECTABLE,
    PINNED_SENSITIVITY_EXCLUDED,

    // relation graph
    UNKNOWN_ENDPOINT,
    SELF_RELATION,
    DUPLICATE_NODE,
    DUPLICATE_RELATION,
    RELATION_KIND_MISMATCH,
    CYCLIC_SUPERSEDE,
    TARGET_NOT_SUPERSEDED,
}

/** A value, not an exception: callers decide whether ERROR blocks a write. */
data class OntologyViolation(
    val code: OntologyCode,
    val severity: OntologySeverity,
    val message: String,
) {
    override fun toString(): String = "[$severity $code] $message"
}
