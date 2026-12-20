package net.kigawa.recl.core.ontology

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DomainClassifierTest {
    private val classifier = DomainClassifier()

    @Test
    fun `repository tier outranks topic and area tiers`() {
        // fact: recl の永続化 = repo:kigawa-net/recl + topic:deploy + topic:storage -> META, not INFRA
        val inference = classifier.infer(setOf("repo:kigawa-net/recl", "topic:deploy", "topic:storage"))
        assertEquals(KnowledgeDomain.META, inference.primary)
        assertEquals(ScopeKind.REPOSITORY, inference.tier)
        assertEquals(mapOf(KnowledgeDomain.META to 1), inference.votes)
    }

    @Test
    fun `majority vote inside the winning tier decides`() {
        // fact: production-llm has 2 AI_ML legacy tokens vs 1 INFRA token
        val inference = classifier.infer(setOf("kigawa-net", "production-llm", "qwen3.8-27b", "worker5"))
        assertEquals(KnowledgeDomain.AI_ML, inference.primary)
        assertEquals(ScopeKind.LEGACY, inference.tier)
        assertEquals(mapOf(KnowledgeDomain.AI_ML to 2, KnowledgeDomain.INFRA to 1), inference.votes)
    }

    @Test
    fun `organization tier falls through when it has no seed rule`() {
        // fact: リソースパック = org:OneServerMC + two repo: scopes -> GAME from the repo tier
        assertEquals(KnowledgeDomain.GAME, classifier.infer(
            setOf("org:OneServerMC", "repo:OneServerMC/RpgCore", "repo:OneServerMC/resource-pack")
        ).primary)
    }

    @Test
    fun `declared domain wins over inference`() {
        val scopes = setOf("domain:game", "repo:kigawa-net/recl")
        assertEquals(setOf(KnowledgeDomain.GAME), classifier.declared(scopes))
        assertEquals(KnowledgeDomain.GAME, classifier.primaryDomain(scopes))
        // inference still reports what the seed rules think, for the DOMAIN_MISMATCH warning
        assertEquals(KnowledgeDomain.META, classifier.infer(scopes).primary)
    }

    @Test
    fun `domain declaration is case-insensitive`() {
        assertEquals(setOf(KnowledgeDomain.INFRA), classifier.declared(setOf("domain:Infra")))
    }

    @Test
    fun `conflicting declarations yield no primary domain`() {
        assertNull(classifier.primaryDomain(setOf("domain:game", "domain:infra")))
    }

    @Test
    fun `unknown domain names are dropped from the declaration`() {
        assertEquals(emptySet(), classifier.declared(setOf("domain:bogus")))
        // falls back to inference so the Context still groups somewhere
        assertEquals(KnowledgeDomain.HOWTO, classifier.primaryDomain(setOf("domain:bogus", "macos")))
    }

    @Test
    fun `unmatched scopes produce no domain instead of a guess`() {
        val inference = classifier.infer(setOf("mystery-token"))
        assertNull(inference.primary)
        assertNull(classifier.primaryDomain(setOf("mystery-token")))
    }

    @Test
    fun `seed rules can be extended without editing the default taxonomy`() {
        val extended = DomainClassifier(
            repositoryRules = DomainClassifier.REPOSITORY_RULES + ("acme/widget" to KnowledgeDomain.PRODUCT),
            tokenRules = DomainClassifier.TOKEN_RULES + ("newspaper" to KnowledgeDomain.PERSONAL),
        )
        assertEquals(KnowledgeDomain.PRODUCT, extended.primaryDomain(setOf("repo:acme/widget")))
        assertEquals(KnowledgeDomain.PERSONAL, extended.primaryDomain(setOf("newspaper")))
        // the untouched default does not know them
        assertNull(classifier.primaryDomain(setOf("repo:acme/widget")))
    }
}
