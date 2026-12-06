package net.kigawa.recl.storage.fortis.remote

import net.kigawa.recl.core.ContextStorage
import net.kigawa.recl.core.testing.ContextStorageContract
import org.junit.jupiter.api.AfterEach

/**
 * 共有の [ContextStorageContract] を**実際の QUIC + mTLS リモート接続**に対して流す。
 * 各テストはサーバ・クライアント・データディレクトリを新規に用意する。
 */
class FortisRemoteKvPortContractTest : ContextStorageContract() {
    private val fixtures = mutableListOf<FortisRemoteFixture>()

    override fun newStorage(): ContextStorage = FortisRemoteFixture.start()
        .also { fixtures += it }
        .storage

    @AfterEach
    fun closeFixtures() {
        fixtures.forEach { it.close() }
        fixtures.clear()
    }
}
