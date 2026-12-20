package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnowledgeGraphTest {
    private val tenant = "tenant-1"
    private val graph = KnowledgeGraph()

    private fun node(
        id: String,
        kind: ContextKind = ContextKind.DECISION,
        status: ContextStatus = ContextStatus.CONFIRMED,
        tenantId: String = tenant,
    ) = KnowledgeGraph.Node(tenantId = tenantId, id = id, kind = kind, status = status)

    private fun relation(
        from: String,
        to: String,
        type: RelationType,
        tenantId: String = tenant,
    ) = ContextRelation(tenantId = tenantId, fromId = from, toId = to, type = type)

    private fun codes(violations: List<OntologyViolation>) = violations.map { it.code }.toSet()

    @Test
    fun `a permitted relation is applied and queryable from both ends`() {
        graph.register(node("arch", ContextKind.ARCHITECTURE))
        graph.register(node("task", ContextKind.TASK))
        val violations = graph.relate(relation("task", "arch", RelationType.IMPLEMENTS))
        assertEquals(emptyList(), violations)
        assertEquals(1, graph.relationCount())

        val outgoing = graph.relationsOf(tenant, "task")
        assertEquals(1, outgoing.size)
        assertEquals(Direction.OUTGOING, outgoing[0].direction)
        assertEquals("arch", outgoing[0].otherId)

        val incoming = graph.relationsOf(tenant, "arch")
        assertEquals(1, incoming.size)
        assertEquals(Direction.INCOMING, incoming[0].direction)
        assertEquals("task", incoming[0].otherId)
        assertEquals(RelationType.IMPLEMENTS, incoming[0].type)
    }

    @Test
    fun `unknown endpoints and self relations are rejected`() {
        graph.register(node("a"))
        val unknown = graph.relate(relation("a", "ghost", RelationType.RELATED_TO))
        assertEquals(setOf(OntologyCode.UNKNOWN_ENDPOINT), codes(unknown))
        assertEquals(0, graph.relationCount())

        val self = graph.relate(relation("a", "a", RelationType.RELATED_TO))
        assertTrue(OntologyCode.SELF_RELATION in codes(self))
        assertEquals(0, graph.relationCount())
    }

    @Test
    fun `endpoints are hidden across tenants`() {
        graph.register(node("a"))
        graph.register(node("b", tenantId = "tenant-2"))
        val violations = graph.relate(relation("a", "b", RelationType.RELATED_TO))
        assertEquals(setOf(OntologyCode.UNKNOWN_ENDPOINT), codes(violations))
    }

    @Test
    fun `duplicate nodes and relations are rejected`() {
        graph.register(node("a"))
        assertEquals(emptyList(), graph.register(node("a")))
        assertTrue(OntologyCode.DUPLICATE_NODE in codes(graph.register(node("a", kind = ContextKind.TASK))))

        graph.register(node("b"))
        graph.relate(relation("a", "b", RelationType.RELATED_TO))
        val duplicate = graph.relate(relation("a", "b", RelationType.RELATED_TO))
        assertEquals(setOf(OntologyCode.DUPLICATE_RELATION), codes(duplicate))
        assertEquals(1, graph.relationCount())
    }

    @Test
    fun `the kind matrix rejects relations that cannot express a claim`() {
        graph.register(node("ref", ContextKind.REFERENCE))
        graph.register(node("dec", ContextKind.DECISION))
        val violations = graph.relate(relation("ref", "dec", RelationType.IMPLEMENTS))
        assertEquals(setOf(OntologyCode.RELATION_KIND_MISMATCH), codes(violations))
        assertEquals(0, graph.relationCount())

        // ... while the same pair works as a plain association
        assertEquals(emptyList(), graph.relate(relation("ref", "dec", RelationType.RELATED_TO)))
        assertEquals(emptyList(), graph.relate(relation("ref", "dec", RelationType.DERIVED_FROM)))
    }

    @Test
    fun `supersede chains may not cycle`() {
        graph.register(node("old"))
        graph.register(node("new"))
        val warnings = graph.relate(relation("new", "old", RelationType.SUPERSEDES))
        assertEquals(setOf(OntologyCode.TARGET_NOT_SUPERSEDED), codes(warnings))
        assertEquals(1, graph.relationCount())

        val cycle = graph.relate(relation("old", "new", RelationType.SUPERSEDES))
        assertEquals(setOf(OntologyCode.CYCLIC_SUPERSEDE, OntologyCode.TARGET_NOT_SUPERSEDED), codes(cycle))
        assertEquals(1, graph.relationCount(), "a rejected relation must not be stored")
    }

    @Test
    fun `a superseded target produces no warning`() {
        graph.register(node("old", status = ContextStatus.SUPERSEDED))
        graph.register(node("new"))
        assertEquals(emptyList(), graph.relate(relation("new", "old", RelationType.SUPERSEDES)))
    }

    @Test
    fun `validateAll re-checks a loaded graph`() {
        graph.register(node("ref", ContextKind.REFERENCE))
        graph.register(node("dec", ContextKind.DECISION))
        graph.register(node("old", status = ContextStatus.SUPERSEDED))
        graph.register(node("new"))
        graph.relate(relation("ref", "dec", RelationType.DERIVED_FROM))
        graph.relate(relation("new", "old", RelationType.SUPERSEDES))
        assertEquals(2, graph.relationCount())
        assertEquals(emptyList(), graph.validateAll())
    }

    @Test
    fun `the second half of a two-key supersede is reported until the target is marked`() {
        graph.register(node("old"))
        graph.register(node("new"))
        val warnings = graph.relate(relation("new", "old", RelationType.SUPERSEDES))
        assertEquals(setOf(OntologyCode.TARGET_NOT_SUPERSEDED), codes(warnings))
        assertEquals(setOf(OntologyCode.TARGET_NOT_SUPERSEDED), codes(graph.validateAll()))

        // marking the target completes the supersede; the warning clears
        assertEquals(emptyList(), graph.update(node("old", status = ContextStatus.SUPERSEDED)))
        assertEquals(emptyList(), graph.validateAll())

        // updating a Context that was never registered is an error, not a silent insert
        val missing = graph.update(node("ghost"))
        assertEquals(setOf(OntologyCode.UNKNOWN_ENDPOINT), codes(missing))
    }

    @Test
    fun `the design doc relation names all exist with a usable kind matrix`() {
        assertEquals(
            setOf(
                "depends_on", "supersedes", "conflicts_with", "related_to",
                "part_of", "derived_from", "implements", "affects",
            ),
            RelationType.entries.map { it.name.lowercase() }.toSet(),
        )
        RelationType.entries.forEach { type ->
            assertTrue(type.sources.isNotEmpty(), "$type needs sources")
            assertTrue(type.targets.isNotEmpty(), "$type needs targets")
        }
    }
}
