package net.kigawa.recl.core.ontology

import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OntologyValidatorTest {
    private val validator = OntologyValidator()

    private fun validate(
        scopes: Set<String>,
        status: ContextStatus = ContextStatus.CONFIRMED,
        pinned: Boolean = false,
        sensitivity: Sensitivity = Sensitivity.INTERNAL,
    ) = validator.validate(scopes, status, pinned, sensitivity)

    private fun codes(violations: List<OntologyViolation>) = violations.map { it.code }.toSet()

    @Test
    fun `malformed scopes are errors and block the write`() {
        val violations = validate(setOf("repo:", "repo:OneServerMC/RpgCore"))
        assertTrue(validator.hasErrors(violations))
        assertEquals(setOf(OntologyCode.MALFORMED_SCOPE), codes(violations))
    }

    @Test
    fun `unknown domain names and conflicting declarations are errors`() {
        assertEquals(setOf(OntologyCode.UNKNOWN_DOMAIN), codes(validate(setOf("domain:bogus"))))
        val conflicting = validate(setOf("domain:game", "domain:infra"))
        assertEquals(setOf(OntologyCode.CONFLICTING_DOMAINS), codes(conflicting))
        assertTrue(validator.hasErrors(conflicting))
    }

    @Test
    fun `unknown prefixes and missing domains are warnings that never block`() {
        val unknownPrefix = validate(setOf("projectx:thing"))
        // the unknown prefix is kept as legacy and simply carries no domain either
        assertEquals(setOf(OntologyCode.UNKNOWN_SCOPE_PREFIX, OntologyCode.NO_DOMAIN), codes(unknownPrefix))
        assertFalse(validator.hasErrors(unknownPrefix))

        val noDomain = validate(setOf("mystery-token"))
        assertEquals(setOf(OntologyCode.NO_DOMAIN), codes(noDomain))
        assertFalse(validator.hasErrors(noDomain))
    }

    @Test
    fun `declared domain that disagrees with seed inference is a warning`() {
        val violations = validate(setOf("domain:game", "repo:kigawa-net/recl"))
        assertEquals(setOf(OntologyCode.DOMAIN_MISMATCH), codes(violations))
        assertFalse(validator.hasErrors(violations))
    }

    @Test
    fun `pinned contexts that cannot be injected are warned about`() {
        val proposed = validate(setOf("repo:kigawa-net/vorelis"), status = ContextStatus.PROPOSED, pinned = true)
        assertEquals(setOf(OntologyCode.PINNED_NOT_INJECTABLE), codes(proposed))

        val confidential = validate(setOf("finance"), pinned = true, sensitivity = Sensitivity.CONFIDENTIAL)
        assertEquals(setOf(OntologyCode.PINNED_SENSITIVITY_EXCLUDED), codes(confidential))

        val injectable = validate(setOf("repo:kigawa-net/vorelis"), pinned = true)
        assertEquals(emptySet(), codes(injectable))
    }

    @Test
    fun `validateScopes reports only scope structure`() {
        assertEquals(setOf(OntologyCode.MALFORMED_SCOPE), codes(validator.validateScopes(setOf("topic:"))))
        assertEquals(emptySet(), codes(validator.validateScopes(setOf("repo:one/infra"))))
        // domain coherence needs the full context and is not part of the scope-only pass
        assertEquals(emptySet(), codes(validator.validateScopes(setOf("mystery-token"))))
    }
}
