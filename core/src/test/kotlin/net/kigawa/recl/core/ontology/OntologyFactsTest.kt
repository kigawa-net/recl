package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The ontology is grounded in the real store: these are the 18 production Contexts read from
 * https://recl.kigawa.net on 2026-12-20 (kind/status/pinned/sensitivity/scopes verbatim).
 * A rule change that reclassifies an existing fact must update this table consciously.
 */
class OntologyFactsTest {
    private data class Fact(
        val id: String,
        val kind: ContextKind,
        val status: ContextStatus,
        val pinned: Boolean,
        val sensitivity: Sensitivity,
        val scopes: Set<String>,
        val expectedDomain: KnowledgeDomain?,
        val expectedCodes: Set<OntologyCode> = emptySet(),
    )

    private val facts = listOf(
        Fact("019b4000", ContextKind.REFERENCE, ContextStatus.PROPOSED, false, Sensitivity.INTERNAL,
            scopes = setOf("food", "personal"), expectedDomain = KnowledgeDomain.PERSONAL),
        Fact("01a12f00", ContextKind.FINDING, ContextStatus.PROPOSED, false, Sensitivity.CONFIDENTIAL,
            scopes = setOf("finance"), expectedDomain = KnowledgeDomain.FINANCE),
        Fact("01a23711", ContextKind.TASK, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:kigawa-net/recl", "topic:deploy", "topic:storage"),
            expectedDomain = KnowledgeDomain.META),
        Fact("01a2371d", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("area:fishing", "repo:OneServerMC/RpgCore"), expectedDomain = KnowledgeDomain.GAME),
        Fact("01a2371e", ContextKind.FINDING, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:life2-project/latte-ai"), expectedDomain = KnowledgeDomain.AI_ML),
        Fact("01a2376d", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("area:fishing", "repo:OneServerMC/RpgCore"), expectedDomain = KnowledgeDomain.GAME),
        Fact("01a23788", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:OneServerMC/doc", "topic:rpg-design"), expectedDomain = KnowledgeDomain.GAME),
        Fact("01a23790", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("org:OneServerMC", "repo:OneServerMC/RpgCore", "repo:OneServerMC/resource-pack"),
            expectedDomain = KnowledgeDomain.GAME),
        Fact("01a2379c", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:kigawa-net/kigawa-net-k8s", "service:nextcloud"),
            expectedDomain = KnowledgeDomain.INFRA),
        Fact("01a237cb", ContextKind.TASK, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:kigawa-net/vorelis"), expectedDomain = KnowledgeDomain.PRODUCT),
        Fact("01a237ce", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("repo:kigawa-net/qorynth"), expectedDomain = KnowledgeDomain.PRODUCT),
        Fact("01a237d7", ContextKind.DECISION, ContextStatus.CONFIRMED, true, Sensitivity.INTERNAL,
            scopes = setOf("repo:kigawa-net/vorelis"), expectedDomain = KnowledgeDomain.PRODUCT),
        Fact("01a294c2", ContextKind.ARCHITECTURE, ContextStatus.PROPOSED, true, Sensitivity.INTERNAL,
            scopes = setOf("kigawa-net", "production-llm", "qwen3.8-27b", "worker5"),
            expectedDomain = KnowledgeDomain.AI_ML,
            expectedCodes = setOf(OntologyCode.PINNED_NOT_INJECTABLE)),
        Fact("01a294c5-rental", ContextKind.DECISION, ContextStatus.CONFIRMED, true, Sensitivity.INTERNAL,
            scopes = emptySet(), expectedDomain = null,
            expectedCodes = setOf(OntologyCode.NO_DOMAIN)),
        Fact("01a294c5-pitch", ContextKind.DECISION, ContextStatus.CONFIRMED, false, Sensitivity.INTERNAL,
            scopes = setOf("akiya", "pitch", "startup-weekend-inuyama"),
            expectedDomain = KnowledgeDomain.BUSINESS),
        Fact("01a294e7", ContextKind.REFERENCE, ContextStatus.CONFIRMED, true, Sensitivity.PUBLIC,
            scopes = setOf("development", "finder", "macos"), expectedDomain = KnowledgeDomain.HOWTO),
        Fact("88b3bce2", ContextKind.DECISION, ContextStatus.CONFIRMED, true, Sensitivity.INTERNAL,
            scopes = setOf("repo:one/infra"), expectedDomain = KnowledgeDomain.INFRA),
        Fact("ff7115d7", ContextKind.FINDING, ContextStatus.CONFIRMED, true, Sensitivity.INTERNAL,
            scopes = setOf("repo:one/infra"), expectedDomain = KnowledgeDomain.INFRA),
    )

    private val classifier = DomainClassifier()
    private val validator = OntologyValidator(classifier)

    @Test
    fun `every production context classifies or reports NO_DOMAIN`() {
        assertEquals(18, facts.size, "the seed table must mirror the production store")
        for (fact in facts) {
            val violations = validator.validate(
                scopes = fact.scopes,
                status = fact.status,
                pinned = fact.pinned,
                sensitivity = fact.sensitivity,
            )
            assertEquals(fact.expectedDomain, classifier.primaryDomain(fact.scopes), fact.id)
            assertEquals(fact.expectedCodes, violations.map { it.code }.toSet(), fact.id)
            assertTrue(
                violations.none { it.severity == OntologySeverity.ERROR },
                "${fact.id} must not be blocked: $violations",
            )
        }
    }

    @Test
    fun `all nine domains are reachable from the seed taxonomy`() {
        val classified = facts.mapNotNull { classifier.primaryDomain(it.scopes) }.toSet()
        assertEquals(KnowledgeDomain.entries.toSet(), classified, "every domain needs at least one fact")
    }

    @Test
    fun `seed tables only reference lowercase keys so lookup never misses`() {
        DomainClassifier.REPOSITORY_RULES.keys.forEach { key -> assertEquals(key, key.lowercase()) }
        DomainClassifier.TOKEN_RULES.keys.forEach { key -> assertEquals(key, key.lowercase()) }
    }
}
