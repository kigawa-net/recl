package net.kigawa.recl.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProductionCapabilityTest {
    @Test
    fun `inventory matches the documented eight capabilities`() {
        val expected = setOf(
            "authoritativeStorageV1",
            "consistentPinnedEnumerationV1",
            "searchIndexV1",
            "verifiedGitHubSourceV1",
            "pinnedContextsV1",
            "promptOutputBarrierV1",
            "durableDispatchReceiptV1",
            "mutationV1",
        )
        assertEquals(expected, ProductionCapability.entries.map { it.wireName }.toSet())
        ProductionCapability.entries.forEach { capability ->
            assertTrue(capability.owner.isNotBlank(), "$capability must declare an owner")
            assertTrue(capability.dependencyIssues.isNotEmpty(), "$capability must declare dependency issues")
            assertTrue(capability.minimalSupportedVersion.isNotBlank(), "$capability must declare a version")
        }
    }

    @Test
    fun `default is fail-closed DISABLED for every capability`() {
        val gate = CapabilityGate()
        ProductionCapability.entries.forEach { capability ->
            assertEquals(CapabilityStatus.DISABLED, gate.statusOf(capability), "$capability must default to DISABLED")
            assertFalse(gate.isEnabled(capability))
        }
    }

    @Test
    fun `test-adapter green never enables production`() {
        val gate = CapabilityGate(
            evidence = mapOf(
                ProductionCapability.MUTATION_V1 to EvidenceSource.TEST_ADAPTER_ONLY,
                ProductionCapability.VERIFIED_GITHUB_SOURCE_V1 to EvidenceSource.TEST_ADAPTER_ONLY,
            ),
        )
        ProductionCapability.entries.forEach { capability ->
            assertEquals(CapabilityStatus.DISABLED, gate.statusOf(capability), "$capability must stay DISABLED on test-adapter evidence")
            assertFailsWith<IllegalStateException> { gate.requireEnabled(capability) }
        }
    }

    @Test
    fun `only production E2E evidence enables`() {
        val gate = CapabilityGate(
            evidence = mapOf(ProductionCapability.MUTATION_V1 to EvidenceSource.PRODUCTION_E2E),
        )
        assertEquals(CapabilityStatus.ENABLED, gate.statusOf(ProductionCapability.MUTATION_V1))
        assertTrue(gate.isEnabled(ProductionCapability.MUTATION_V1))
        gate.requireEnabled(ProductionCapability.MUTATION_V1)
        // Everything else stays disabled.
        assertEquals(CapabilityStatus.DISABLED, gate.statusOf(ProductionCapability.AUTHORITATIVE_STORAGE_V1))
    }

    @Test
    fun `unsupported and unavailable override evidence`() {
        val gate = CapabilityGate(
            evidence = mapOf(
                ProductionCapability.CONSISTENT_PINNED_ENUMERATION_V1 to EvidenceSource.PRODUCTION_E2E,
                ProductionCapability.PROMPT_OUTPUT_BARRIER_V1 to EvidenceSource.PRODUCTION_E2E,
            ),
            unsupported = setOf(ProductionCapability.CONSISTENT_PINNED_ENUMERATION_V1),
            unavailable = setOf(ProductionCapability.PROMPT_OUTPUT_BARRIER_V1),
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, gate.statusOf(ProductionCapability.CONSISTENT_PINNED_ENUMERATION_V1))
        assertEquals(CapabilityStatus.UNAVAILABLE, gate.statusOf(ProductionCapability.PROMPT_OUTPUT_BARRIER_V1))
        assertFailsWith<IllegalStateException> { gate.requireEnabled(ProductionCapability.CONSISTENT_PINNED_ENUMERATION_V1) }
        assertFailsWith<IllegalStateException> { gate.requireEnabled(ProductionCapability.PROMPT_OUTPUT_BARRIER_V1) }
    }

    @Test
    fun `a capability cannot be unsupported and unavailable at once`() {
        assertFailsWith<IllegalArgumentException> {
            CapabilityGate(
                unsupported = setOf(ProductionCapability.MUTATION_V1),
                unavailable = setOf(ProductionCapability.MUTATION_V1),
            )
        }
    }
}
