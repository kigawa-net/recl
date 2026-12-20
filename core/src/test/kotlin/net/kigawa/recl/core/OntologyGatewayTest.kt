package net.kigawa.recl.core

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The ontology write boundary: structural scope errors (ERROR severity) are rejected by
 * TrustedMutationGateway, while advisory warnings still store the Context.
 */
class OntologyGatewayTest {
    private class FakeStorage : ContextStorage {
        private val rows = LinkedHashMap<String, StoredContext>()
        private var revision = 0L

        override fun get(tenantId: String, id: String): ReadResult =
            rows["$tenantId/$id"]?.let { ReadResult.Found(it) } ?: ReadResult.NotFound

        override fun createIfAbsent(value: ContextAggregate): WriteResult {
            val key = "${value.tenantId}/${value.id}"
            if (rows.containsKey(key)) return WriteResult.Conflict
            val stored = StoredContext(value, ++revision)
            rows[key] = stored
            return WriteResult.Applied(stored)
        }

        override fun compareAndSwap(
            tenantId: String, id: String, expectedStorageRevision: Long, value: ContextAggregate,
        ): WriteResult {
            val current = rows["$tenantId/$id"] ?: return WriteResult.Conflict
            if (current.storageRevision != expectedStorageRevision) return WriteResult.Conflict
            val stored = StoredContext(value, ++revision)
            rows["$tenantId/$id"] = stored
            return WriteResult.Applied(stored)
        }
    }

    private val principal = Principal("tenant-1", "owner-1")
    private val gateway = TrustedMutationGateway(
        contextService = ContextService(FakeStorage()),
        authenticator = SessionAuthenticator { credential -> if (credential == "ok") principal else null },
    )

    private var nextId = 0

    /** UUIDv7-shaped and unique: a Context ID is created once, and receipts reject a replayed requestId. */
    private fun newId(marker: Char): String {
        nextId += 1
        return "019b4000-%04d-7a21-%s311-123456789abc".format(nextId, marker)
    }

    private fun create(
        scopes: Set<String>,
        status: ContextStatus = ContextStatus.CONFIRMED,
        pinned: Boolean = false,
        contextId: String = newId('8'),
        requestId: String = newId('9'),
    ) = gateway.create(
        "ok",
        CreateContextMutation(
            contextId = contextId,
            requestId = requestId,
            kind = ContextKind.DECISION,
            status = status,
            title = "title",
            summary = "summary",
            content = "content",
            scopes = scopes,
            pinned = pinned,
        ),
    )

    @Test
    fun `structurally impossible scopes are rejected`() {
        assertEquals(MutationResult.InvalidRequest, create(setOf("repo:")))
        assertEquals(MutationResult.InvalidRequest, create(setOf("domain:bogus")))
        assertEquals(MutationResult.InvalidRequest, create(setOf("domain:game", "domain:infra")))
    }

    @Test
    fun `ordinary and legacy scopes still store`() {
        assertEquals(MutationResult.Applied(1), create(setOf("project:recl")))
        assertEquals(MutationResult.Applied(1), create(setOf("repo:one/infra")))
        // unknown prefix is a warning: it must not break existing clients
        assertEquals(MutationResult.Applied(1), create(setOf("projectx:thing")))
        // no domain at all is a warning too
        assertEquals(MutationResult.Applied(1), create(setOf("mystery-token")))
    }

    @Test
    fun `advisory pinned warnings never block a write`() {
        assertEquals(
            MutationResult.Applied(1),
            create(setOf("repo:kigawa-net/vorelis"), status = ContextStatus.PROPOSED, pinned = true),
        )
    }

    @Test
    fun `patch scopes go through the same structural check`() {
        val contextId = newId('8')
        assertEquals(
            MutationResult.Applied(1),
            create(setOf("repo:one/infra"), contextId = contextId),
        )
        val update = gateway.update(
            "ok",
            UpdateContextMutation(
                contextId = contextId,
                requestId = newId('b'),
                expectedContentRevision = 1,
                patch = ContextPatch(scopes = setOf("topic:")),
            ),
        )
        assertEquals(MutationResult.InvalidRequest, update)

        val valid = gateway.update(
            "ok",
            UpdateContextMutation(
                contextId = contextId,
                requestId = newId('a'),
                expectedContentRevision = 1,
                patch = ContextPatch(scopes = setOf("topic:deploy")),
            ),
        )
        assertEquals(MutationResult.Applied(2), valid)
    }

    @Test
    fun `authentication still precedes ontology checks`() {
        assertEquals(
            MutationResult.Forbidden,
            gateway.create(
                "nope",
                CreateContextMutation(
                    contextId = "019b4000-1234-7a21-8b31-123456789abc",
                    requestId = "019b4000-1234-7a21-9b31-123456789abc",
                    kind = ContextKind.DECISION,
                    status = ContextStatus.CONFIRMED,
                    title = "t",
                    summary = "s",
                    content = "c",
                    scopes = setOf("repo:"),
                ),
            ),
        )
    }
}
