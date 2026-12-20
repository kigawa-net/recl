package net.kigawa.recl.core.ontology

/**
 * Infers a primary [KnowledgeDomain] from scopes when the author did not declare `domain:`.
 *
 * Inference is **advisory**: a declared `domain:` scope always wins, and a Context with no
 * matching rule is reported as `NO_DOMAIN` rather than guessed. The rules are a seed taxonomy
 * extracted from the first production Contexts (18 records read 2026-12-20, enumerated in
 * docs/ontology.md §4); pass extra maps to extend it instead of editing the seed.
 *
 * Resolution is deterministic:
 * 1. only scopes of the highest tier that has at least one recognized token vote
 *    ([INFERENCE_TIERS]: repository > organization > service > topic > area > legacy),
 * 2. within that tier the majority domain wins,
 * 3. equal votes fall back to [KnowledgeDomain] declaration order.
 */
class DomainClassifier(
    private val repositoryRules: Map<String, KnowledgeDomain> = REPOSITORY_RULES,
    private val tokenRules: Map<String, KnowledgeDomain> = TOKEN_RULES,
) {
    data class Inference(
        val primary: KnowledgeDomain?,
        /** Votes of the winning tier only. */
        val votes: Map<KnowledgeDomain, Int>,
        val tier: ScopeKind?,
    )

    /** Domains the author declared with `domain:`. Unknown names are dropped; the validator reports them. */
    fun declared(scopes: Set<String>): Set<KnowledgeDomain> =
        scopes.mapNotNull { runCatching { ScopeQualifier.parse(it) }.getOrNull() }
            .filter { it.kind == ScopeKind.DOMAIN }
            .mapNotNull { KnowledgeDomain.find(it.value) }
            .toSet()

    /** Seed-rule inference for one Context. */
    fun infer(scopes: Set<String>): Inference {
        val parsed = scopes.mapNotNull { runCatching { ScopeQualifier.parse(it) }.getOrNull() }
        for (tier in INFERENCE_TIERS) {
            val votes = mutableMapOf<KnowledgeDomain, Int>()
            for (qualifier in parsed.filter { it.kind == tier }) {
                val domain = domainOf(qualifier) ?: continue
                votes[domain] = (votes[domain] ?: 0) + 1
            }
            if (votes.isNotEmpty()) return Inference(majority(votes), votes, tier)
        }
        return Inference(null, emptyMap(), null)
    }

    /**
     * The domain to display or group by: the single declared domain when unambiguous,
     * otherwise the inferred one. Returns null when the declaration conflicts or nothing matches.
     */
    fun primaryDomain(scopes: Set<String>): KnowledgeDomain? {
        val declared = declared(scopes)
        if (declared.size > 1) return null
        if (declared.size == 1) return declared.single()
        return infer(scopes).primary
    }

    private fun domainOf(qualifier: ScopeQualifier): KnowledgeDomain? = when (qualifier.kind) {
        ScopeKind.REPOSITORY -> repositoryRules[qualifier.value.lowercase()]
        else -> tokenRules[qualifier.value.lowercase()]
    }

    private fun majority(votes: Map<KnowledgeDomain, Int>): KnowledgeDomain {
        val top = votes.values.max()
        return votes.filterValues { it == top }.keys.minBy { it.ordinal }
    }

    companion object {
        /** Highest tier with at least one recognized token decides; ties inside a tier are majority votes. */
        val INFERENCE_TIERS: List<ScopeKind> = listOf(
            ScopeKind.REPOSITORY,
            ScopeKind.ORGANIZATION,
            ScopeKind.SERVICE,
            ScopeKind.TOPIC,
            ScopeKind.AREA,
            ScopeKind.LEGACY,
        )

        /** Keys are lowercase `repo:` values. */
        val REPOSITORY_RULES: Map<String, KnowledgeDomain> = mapOf(
            "kigawa-net/recl" to KnowledgeDomain.META,
            "kigawa-net/kigawa-net-k8s" to KnowledgeDomain.INFRA,
            "kigawa-net/vorelis" to KnowledgeDomain.PRODUCT,
            "kigawa-net/qorynth" to KnowledgeDomain.PRODUCT,
            "one/infra" to KnowledgeDomain.INFRA,
            "oneservermc/rpgcore" to KnowledgeDomain.GAME,
            "oneservermc/doc" to KnowledgeDomain.GAME,
            "oneservermc/resource-pack" to KnowledgeDomain.GAME,
            "life2-project/latte-ai" to KnowledgeDomain.AI_ML,
        )

        /** Keys are lowercase scope values: topic/area/service tokens first, then legacy tokens. */
        val TOKEN_RULES: Map<String, KnowledgeDomain> = mapOf(
            // topic / area / service scopes
            "fishing" to KnowledgeDomain.GAME,
            "rpg-design" to KnowledgeDomain.GAME,
            "deploy" to KnowledgeDomain.INFRA,
            "storage" to KnowledgeDomain.INFRA,
            "nextcloud" to KnowledgeDomain.INFRA,
            // legacy free-form tokens (no prefix) recorded before the taxonomy existed
            "personal" to KnowledgeDomain.PERSONAL,
            "food" to KnowledgeDomain.PERSONAL,
            "finance" to KnowledgeDomain.FINANCE,
            "akiya" to KnowledgeDomain.BUSINESS,
            "pitch" to KnowledgeDomain.BUSINESS,
            "startup-weekend-inuyama" to KnowledgeDomain.BUSINESS,
            "macos" to KnowledgeDomain.HOWTO,
            "finder" to KnowledgeDomain.HOWTO,
            "production-llm" to KnowledgeDomain.AI_ML,
            "qwen3.8-27b" to KnowledgeDomain.AI_ML,
            "worker3" to KnowledgeDomain.INFRA,
            "worker4" to KnowledgeDomain.INFRA,
            "worker5" to KnowledgeDomain.INFRA,
        )
    }
}
