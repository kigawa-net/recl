package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextKind

/**
 * Directed relation between two Contexts. The eight names are the relation types reserved by
 * docs/design.md §3 ("Relation types: depends_on, supersedes, conflicts_with, related_to,
 * part_of, derived_from, implements, affects"); the enum name is the wire-stable spelling.
 *
 * Each type constrains which [ContextKind] pairs it may connect. The matrix is intentionally
 * conservative: a relation that cannot express a meaningful claim is rejected instead of
 * stored as noise.
 */
enum class RelationType(
    val sources: Set<ContextKind>,
    val targets: Set<ContextKind>,
) {
    /** Source cannot stand without the target (a task blocked by a decision). */
    DEPENDS_ON(
        sources = setOf(ContextKind.TASK, ContextKind.DECISION, ContextKind.ARCHITECTURE),
        targets = ContextKind.entries.toSet(),
    ),

    /** Source replaces the target; the target should end up SUPERSEDED (two-key, non-atomic). */
    SUPERSEDES(
        sources = ContextKind.entries.toSet(),
        targets = ContextKind.entries.toSet(),
    ),

    /** The two claims cannot both hold. */
    CONFLICTS_WITH(
        sources = ContextKind.entries.toSet(),
        targets = ContextKind.entries.toSet(),
    ),

    /** Weak association; the default when no stronger type applies. */
    RELATED_TO(
        sources = ContextKind.entries.toSet(),
        targets = ContextKind.entries.toSet(),
    ),

    /** Source is a component of the target (sub-task, sub-decision, sub-design). */
    PART_OF(
        sources = setOf(ContextKind.TASK, ContextKind.DECISION, ContextKind.ARCHITECTURE, ContextKind.REFERENCE),
        targets = setOf(ContextKind.TASK, ContextKind.DECISION, ContextKind.ARCHITECTURE),
    ),

    /** Source was obtained from the target (a finding derived from an experiment). */
    DERIVED_FROM(
        sources = setOf(ContextKind.FINDING, ContextKind.DECISION, ContextKind.REFERENCE),
        targets = ContextKind.entries.toSet(),
    ),

    /** Source puts the target into effect (a task implementing an architecture). */
    IMPLEMENTS(
        sources = setOf(ContextKind.TASK, ContextKind.DECISION),
        targets = setOf(ContextKind.ARCHITECTURE, ContextKind.DECISION, ContextKind.CONSTRAINT),
    ),

    /** Source has an effect on whatever the target describes (a change affecting a node). */
    AFFECTS(
        sources = setOf(ContextKind.TASK, ContextKind.FINDING, ContextKind.DECISION, ContextKind.ARCHITECTURE),
        targets = ContextKind.entries.toSet(),
    ),
    ;

    fun permits(source: ContextKind, target: ContextKind): Boolean =
        source in sources && target in targets
}

/**
 * One asserted relation. Endpoints are Context IDs inside one tenant; relations are never a
 * cross-tenant grant. Persistence is not wired yet: relations live in [KnowledgeGraph] until a
 * mutation digest that covers them (recl.mutation.v5) exists — see docs/ontology.md §6.
 */
data class ContextRelation(
    val tenantId: String,
    val fromId: String,
    val toId: String,
    val type: RelationType,
    val note: String? = null,
) {
    init {
        require(tenantId.isNotBlank() && fromId.isNotBlank() && toId.isNotBlank())
        require(note == null || note.length <= 256)
    }
}
