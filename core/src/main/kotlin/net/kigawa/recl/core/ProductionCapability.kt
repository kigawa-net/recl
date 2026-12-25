package net.kigawa.recl.core

/**
 * The eight production capabilities tracked in the capability inventory
 * (docs/production-capability-gate.md, recl #65). Names and metadata here are the single
 * source of truth; the doc table must match this file.
 */
enum class ProductionCapability(
    /** The camelCase identifier used in docs/production-capability-gate.md and recl #65. */
    val wireName: String,
    val owner: String,
    val dependencyIssues: List<String>,
    val provider: String,
    val minimalSupportedVersion: String,
) {
    AUTHORITATIVE_STORAGE_V1(
        wireName = "authoritativeStorageV1",
        owner = ":core/:storage-fortis",
        dependencyIssues = listOf("recl#14"),
        provider = "Fortis",
        minimalSupportedVersion = "1.0.0",
    ),
    CONSISTENT_PINNED_ENUMERATION_V1(
        wireName = "consistentPinnedEnumerationV1",
        owner = ":storage-fortis",
        dependencyIssues = listOf("recl#45"),
        provider = "Fortis",
        minimalSupportedVersion = "1.0.0",
    ),
    SEARCH_INDEX_V1(
        wireName = "searchIndexV1",
        owner = ":index/:core",
        dependencyIssues = listOf("recl#5", "recl#6", "recl#10"),
        provider = "Qdrant",
        minimalSupportedVersion = "1.0.0",
    ),
    VERIFIED_GITHUB_SOURCE_V1(
        wireName = "verifiedGitHubSourceV1",
        owner = ":source-github",
        dependencyIssues = listOf("recl#39", "recl#54", "recl#63"),
        provider = "GitHub App",
        minimalSupportedVersion = "2026-10-12",
    ),
    PINNED_CONTEXTS_V1(
        wireName = "pinnedContextsV1",
        owner = ":mcp/:api-rest",
        dependencyIssues = listOf("recl#21", "recl#40"),
        provider = "-",
        minimalSupportedVersion = "1.0.0",
    ),
    PROMPT_OUTPUT_BARRIER_V1(
        wireName = "promptOutputBarrierV1",
        owner = ":core",
        dependencyIssues = listOf("recl#56", "recl#59"),
        provider = "Kivra Model Gateway",
        minimalSupportedVersion = "1.0.0",
    ),
    DURABLE_DISPATCH_RECEIPT_V1(
        wireName = "durableDispatchReceiptV1",
        owner = ":core",
        dependencyIssues = listOf("recl#61", "recl#63"),
        provider = "Kivra Model Gateway",
        minimalSupportedVersion = "1.0.0",
    ),
    MUTATION_V1(
        wireName = "mutationV1",
        owner = ":core/:storage-fortis",
        dependencyIssues = listOf("recl#16"),
        provider = "Fortis + Qdrant",
        minimalSupportedVersion = "1.0.0",
    ),
}

enum class CapabilityStatus {
    /** Provider evidence from a production E2E run exists. Writable in production. */
    ENABLED,

    /** Implemented at most in test adapters; no production evidence. The fail-closed default. */
    DISABLED,

    /** The provider does not offer the capability. Must remain disabled. */
    UNSUPPORTED,

    /** The provider is down or under maintenance. Recovery requires re-verification. */
    UNAVAILABLE,
}

/** Where a capability's evidence came from. Only production E2E runs enable a capability;
 * a green run against a test-only adapter is deliberately not sufficient (recl #65 acceptance).
 */
enum class EvidenceSource {
    /** InMemory/test-adapter green. Never enough to enable production. */
    TEST_ADAPTER_ONLY,

    /** Reproducible cross-repo E2E evidence with audit trail (Owner-approved). */
    PRODUCTION_E2E,
}

/**
 * Fail-closed gate over [ProductionCapability]. A capability is ENABLED only when production
 * E2E evidence was explicitly registered; every other state — no evidence, test-adapter-only
 * evidence, unsupported or unavailable provider — resolves to a non-enabled status. Callers that
 * are about to perform a production-relevant action must call [requireEnabled] first.
 */
class CapabilityGate(
    private val evidence: Map<ProductionCapability, EvidenceSource> = emptyMap(),
    private val unsupported: Set<ProductionCapability> = emptySet(),
    private val unavailable: Set<ProductionCapability> = emptySet(),
) {
    init {
        require(unsupported.none { it in unavailable }) {
            "capability cannot be both UNSUPPORTED and UNAVAILABLE: ${unsupported intersect unavailable}"
        }
    }

    fun statusOf(capability: ProductionCapability): CapabilityStatus = when {
        capability in unsupported -> CapabilityStatus.UNSUPPORTED
        capability in unavailable -> CapabilityStatus.UNAVAILABLE
        evidence[capability] == EvidenceSource.PRODUCTION_E2E -> CapabilityStatus.ENABLED
        else -> CapabilityStatus.DISABLED
    }

    fun isEnabled(capability: ProductionCapability): Boolean =
        statusOf(capability) == CapabilityStatus.ENABLED

    /** Throws [IllegalStateException] unless the capability is ENABLED. */
    fun requireEnabled(capability: ProductionCapability) {
        val status = statusOf(capability)
        check(status == CapabilityStatus.ENABLED) {
            "capability $capability is $status, not ENABLED; refusing to proceed (fail-closed)"
        }
    }
}
