package net.kigawa.recl.core.ontology

/** How a single scope string classifies a Context. */
enum class ScopeKind {
    /** `domain:<name>` — the only authoritative domain declaration. */
    DOMAIN,

    /** `repo:<org>/<name>` — exact-match repository filter (docs/design.md §3). */
    REPOSITORY,

    /** `org:<name>`. */
    ORGANIZATION,
    /** `project:<name>`. */
    PROJECT,
    /** `module:<name>`. */
    MODULE,
    /** `branch:<name>`. */
    BRANCH,
    /** `task:<name>`. */
    TASK,
    /** `topic:<name>` — subject-matter tag. */
    TOPIC,
    /** `area:<name>` — subject-matter tag (historical alias of topic). */
    AREA,
    /** `service:<name>` — deployed service. */
    SERVICE,

    /**
     * The literal scope `global`. Reserved by PinnedContextReader: it widens a pinned query
     * inside the authenticated tenant and never crosses tenants.
     */
    GLOBAL,

    /** No recognized prefix. Legacy free-form tokens written before this taxonomy existed. */
    LEGACY,
}

/**
 * One parsed scope. Scopes stay relevance filters: parsing and classification never grant
 * read or write rights (docs/pinned-context.md, "Scope and security blockers").
 */
data class ScopeQualifier(val kind: ScopeKind, val value: String, val raw: String) {
    companion object {
        /** Mirrors the gateway limit (TrustedMutationGateway: scope length <= 256). */
        const val MAX_LENGTH = 256

        private val PREFIXES = mapOf(
            "domain" to ScopeKind.DOMAIN,
            "repo" to ScopeKind.REPOSITORY,
            "repository" to ScopeKind.REPOSITORY,
            "org" to ScopeKind.ORGANIZATION,
            "organization" to ScopeKind.ORGANIZATION,
            "project" to ScopeKind.PROJECT,
            "module" to ScopeKind.MODULE,
            "branch" to ScopeKind.BRANCH,
            "task" to ScopeKind.TASK,
            "topic" to ScopeKind.TOPIC,
            "area" to ScopeKind.AREA,
            "service" to ScopeKind.SERVICE,
        )

        /**
         * @throws IllegalArgumentException when the scope is structurally impossible: blank,
         * over-long, or a prefix with an empty value (e.g. `repo:`).
         */
        fun parse(raw: String): ScopeQualifier {
            require(raw.isNotBlank() && raw.length <= MAX_LENGTH) {
                "scope must be 1..$MAX_LENGTH chars: '$raw'"
            }
            if (raw == GLOBAL_SCOPE) return ScopeQualifier(ScopeKind.GLOBAL, raw, raw)
            val separator = raw.indexOf(':')
            if (separator < 0) return ScopeQualifier(ScopeKind.LEGACY, raw, raw)
            val value = raw.substring(separator + 1)
            require(value.isNotBlank()) { "scope value must not be empty: '$raw'" }
            val kind = PREFIXES[raw.substring(0, separator).lowercase()]
                ?: return ScopeQualifier(ScopeKind.LEGACY, raw, raw)
            return ScopeQualifier(kind, value, raw)
        }

        /** A colon-prefixed scope whose prefix the taxonomy does not know. */
        fun hasUnknownPrefix(raw: String): Boolean {
            if (raw == GLOBAL_SCOPE || !raw.contains(':')) return false
            val prefix = raw.substring(0, raw.indexOf(':')).lowercase()
            return prefix !in PREFIXES
        }

        const val GLOBAL_SCOPE = "global"
    }
}
