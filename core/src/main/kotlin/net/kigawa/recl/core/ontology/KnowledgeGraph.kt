package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextStatus

/**
 * In-memory relation graph over Contexts, with ontology validation on every write.
 *
 * Scope and limits (docs/ontology.md §6):
 * - relations are tenant-scoped and never widen authorization;
 * - [relate] applies the relation only when no ERROR is returned; WARNINGs are advisory;
 * - `supersedes` is acyclic and its target should already be SUPERSEDED, but the two-key
 *   supersede is deliberately NOT atomic (docs/design.md §6) — the graph records the first
 *   half and reports the missing second half as TARGET_NOT_SUPERSEDED;
 * - persistence is not wired: relations are not part of ContextAggregate, so they survive
 *   only as long as this graph does. Promoting them to storage requires a mutation digest
 *   that covers them (recl.mutation.v5) plus a storage adapter change.
 *
 * Not thread-safe; callers serialize access like the rest of the Core single-key paths.
 */
class KnowledgeGraph {
    data class Node(
        val tenantId: String,
        val id: String,
        val kind: ContextKind,
        val status: ContextStatus,
        val domains: Set<KnowledgeDomain> = emptySet(),
    ) {
        init {
            require(tenantId.isNotBlank() && id.isNotBlank())
        }
    }

    private val nodes = LinkedHashMap<String, Node>()
    private val relations = LinkedHashMap<String, ContextRelation>()

    private fun nodeKey(tenantId: String, id: String) = "$tenantId/$id"

    private fun relationKey(relation: ContextRelation): String =
        "${relation.tenantId}/${relation.fromId}/${relation.toId}/${relation.type}"

    /** Registers a Context endpoint. Re-registering the identical node is idempotent. */
    fun register(node: Node): List<OntologyViolation> {
        val key = nodeKey(node.tenantId, node.id)
        val existing = nodes[key] ?: run {
            nodes[key] = node
            return emptyList()
        }
        return if (existing == node) {
            emptyList()
        } else {
            listOf(
                OntologyViolation(
                    OntologyCode.DUPLICATE_NODE, OntologySeverity.ERROR,
                    "context ${node.id} already registered with $existing, refusing $node",
                )
            )
        }
    }

    /**
     * Replaces a registered node, which is how status changes reach the graph — most notably
     * marking the supersede target SUPERSEDED after [relate] reported TARGET_NOT_SUPERSEDED.
     */
    fun update(node: Node): List<OntologyViolation> {
        val key = nodeKey(node.tenantId, node.id)
        if (!nodes.containsKey(key)) {
            return listOf(
                OntologyViolation(
                    OntologyCode.UNKNOWN_ENDPOINT, OntologySeverity.ERROR,
                    "context ${node.id} is not registered in tenant ${node.tenantId}",
                )
            )
        }
        nodes[key] = node
        return emptyList()
    }

    /** Applies the relation when no ERROR is returned; warnings travel with the result. */
    fun relate(relation: ContextRelation): List<OntologyViolation> {
        val violations = check(relation, includeDuplicate = true)
        if (violations.any { it.severity == OntologySeverity.ERROR }) return violations
        relations[relationKey(relation)] = relation
        return violations
    }

    /** All relations of one Context, in insertion order. */    fun relationsOf(tenantId: String, contextId: String): List<OntologyRelationView> =
        relations.values
            .filter { it.tenantId == tenantId && (it.fromId == contextId || it.toId == contextId) }
            .map { viewOf(it, contextId) }

    /** Re-checks every stored relation; use after bulk loads or node status changes. */
    fun validateAll(): List<OntologyViolation> =
        relations.values.flatMap { check(it, includeDuplicate = false) }

    fun nodeCount(): Int = nodes.size
    fun relationCount(): Int = relations.size

    private fun viewOf(relation: ContextRelation, contextId: String): OntologyRelationView =
        if (relation.fromId == contextId) {
            OntologyRelationView(relation, direction = Direction.OUTGOING, otherId = relation.toId)
        } else {
            OntologyRelationView(relation, direction = Direction.INCOMING, otherId = relation.fromId)
        }

    private fun check(relation: ContextRelation, includeDuplicate: Boolean): List<OntologyViolation> {
        val violations = mutableListOf<OntologyViolation>()
        val from = nodes[nodeKey(relation.tenantId, relation.fromId)]
        val to = nodes[nodeKey(relation.tenantId, relation.toId)]
        if (from == null) {
            violations += OntologyViolation(
                OntologyCode.UNKNOWN_ENDPOINT, OntologySeverity.ERROR,
                "relation source ${relation.fromId} is not registered in tenant ${relation.tenantId}",
            )
        }
        if (to == null) {
            violations += OntologyViolation(
                OntologyCode.UNKNOWN_ENDPOINT, OntologySeverity.ERROR,
                "relation target ${relation.toId} is not registered in tenant ${relation.tenantId}",
            )
        }
        if (relation.fromId == relation.toId) {
            violations += OntologyViolation(
                OntologyCode.SELF_RELATION, OntologySeverity.ERROR,
                "relation ${relation.type} points a Context at itself: ${relation.fromId}",
            )
        }
        if (includeDuplicate && relations.containsKey(relationKey(relation))) {
            violations += OntologyViolation(
                OntologyCode.DUPLICATE_RELATION, OntologySeverity.ERROR,
                "relation already exists: $relation",
            )
        }
        if (from != null && to != null && !relation.type.permits(from.kind, to.kind)) {
            violations += OntologyViolation(
                OntologyCode.RELATION_KIND_MISMATCH, OntologySeverity.ERROR,
                "${relation.type} does not permit ${from.kind} -> ${to.kind} (${relation.fromId} -> ${relation.toId})",
            )
        }
        if (relation.type == RelationType.SUPERSEDES && from != null && to != null) {
            if (createsSupersedeCycle(relation)) {
                violations += OntologyViolation(
                    OntologyCode.CYCLIC_SUPERSEDE, OntologySeverity.ERROR,
                    "supersede cycle through ${relation.fromId} -> ${relation.toId}",
                )
            }
            if (to.status != ContextStatus.SUPERSEDED) {
                violations += OntologyViolation(
                    OntologyCode.TARGET_NOT_SUPERSEDED, OntologySeverity.WARNING,
                    "target ${relation.toId} has status=${to.status}: superseding spans two keys and is not " +
                        "atomic (docs/design.md §6), mark the target SUPERSEDED explicitly",
                )
            }
        }
        return violations
    }

    /** True when following outgoing supersede edges from the new target reaches the new source. */
    private fun createsSupersedeCycle(relation: ContextRelation): Boolean {
        val visited = mutableSetOf<String>()
        var current: String? = relation.toId
        while (current != null && visited.add(current)) {
            if (current == relation.fromId) return true
            current = supersedeTarget(relation.tenantId, current)
        }
        return false
    }

    private fun supersedeTarget(tenantId: String, contextId: String): String? =
        relations.values.firstOrNull {
            it.type == RelationType.SUPERSEDES && it.tenantId == tenantId && it.fromId == contextId
        }?.toId
}

enum class Direction { OUTGOING, INCOMING }

/** One end of a relation as seen from a Context. */
data class OntologyRelationView(
    val relation: ContextRelation,
    val direction: Direction,
    /** The Context on the other end. */
    val otherId: String,
) {
    val type: RelationType get() = relation.type
}
