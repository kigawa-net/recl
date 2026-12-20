package net.kigawa.recl.core.ontology

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopeQualifierTest {
    @Test
    fun `prefixed scopes parse into their taxonomy kind`() {
        assertEquals(ScopeKind.REPOSITORY, ScopeQualifier.parse("repo:kigawa-net/recl").kind)
        assertEquals("kigawa-net/recl", ScopeQualifier.parse("repo:kigawa-net/recl").value)
        assertEquals(ScopeKind.ORGANIZATION, ScopeQualifier.parse("org:OneServerMC").kind)
        assertEquals(ScopeKind.SERVICE, ScopeQualifier.parse("service:nextcloud").kind)
        assertEquals(ScopeKind.TOPIC, ScopeQualifier.parse("topic:deploy").kind)
        assertEquals(ScopeKind.AREA, ScopeQualifier.parse("area:fishing").kind)
        assertEquals(ScopeKind.DOMAIN, ScopeQualifier.parse("domain:infra").kind)
        assertEquals(ScopeKind.PROJECT, ScopeQualifier.parse("project:test").kind)
        // historical alias and quoted values must keep working (ContextRestApiTest, DashboardTest)
        assertEquals(ScopeKind.REPOSITORY, ScopeQualifier.parse("repo:\"quoted\"").kind)
        assertEquals(ScopeKind.GLOBAL, ScopeQualifier.parse("global").kind)
    }

    @Test
    fun `unprefixed scopes stay legacy`() {
        val legacy = ScopeQualifier.parse("personal")
        assertEquals(ScopeKind.LEGACY, legacy.kind)
        assertEquals("personal", legacy.value)
        assertFalse(ScopeQualifier.hasUnknownPrefix("personal"))
        assertFalse(ScopeQualifier.hasUnknownPrefix("global"))
    }

    @Test
    fun `colon prefix the taxonomy does not know is legacy but flagged`() {
        val qualifier = ScopeQualifier.parse("projectx:whatever")
        assertEquals(ScopeKind.LEGACY, qualifier.kind)
        assertTrue(ScopeQualifier.hasUnknownPrefix("projectx:whatever"))
        assertFalse(ScopeQualifier.hasUnknownPrefix("project:recl"))
    }

    @Test
    fun `structurally impossible scopes throw`() {
        assertFailsWith<IllegalArgumentException> { ScopeQualifier.parse("") }
        assertFailsWith<IllegalArgumentException> { ScopeQualifier.parse("   ") }
        assertFailsWith<IllegalArgumentException> { ScopeQualifier.parse("repo:") }
        assertFailsWith<IllegalArgumentException> { ScopeQualifier.parse("topic:   ") }
        assertFailsWith<IllegalArgumentException> { ScopeQualifier.parse("x".repeat(ScopeQualifier.MAX_LENGTH + 1)) }
    }
}
