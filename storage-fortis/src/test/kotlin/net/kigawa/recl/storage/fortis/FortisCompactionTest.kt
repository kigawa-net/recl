package net.kigawa.recl.storage.fortis

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FortisCompactionTest {
    @Test
    fun test_compaction_via_afterPage() {
        val fake = FaithfulFortisKvFake(pageCap = 2)
        repeat(3) { fake.putRawForTest("prefix/key-$it", byteArrayOf(it.toByte())) }

        var floor = 0L
        fake.afterPage = { served ->
            if (served == 1) {
                fake.putRawForTest("prefix/later", byteArrayOf(4))
                floor = (fake.getLinearizable("prefix/later") as FortisRead.Value).revision
                fake.compactForTest(floor)
            }
        }
        val first = assertInstanceOf(FortisScanResult.Page::class.java,
            fake.scanPrefix("prefix/", 2, null, null))
        val page = fake.scanPrefix("prefix/", 2, null, first.nextCursor)
        assertEquals(FortisScanResult.RevisionCompacted(floor), page)
    }

    @Test
    fun test_scan_below_compaction_floor_returns_revision_compacted() {
        val fake = FaithfulFortisKvFake()
        repeat(3) { fake.putRawForTest("prefix/key-$it", byteArrayOf(it.toByte())) }
        val floor = fake.getLinearizable("prefix/key-2").let { (it as FortisRead.Value).revision }
        fake.compactForTest(floor)

        assertEquals(FortisScanResult.RevisionCompacted(floor),
            fake.scanPrefix("prefix/", 2, floor - 1, null))
    }

    @Test
    fun test_scan_at_floor_still_readable_after_discard() {
        val fake = FaithfulFortisKvFake()
        fake.putRawForTest("p/a", byteArrayOf(1))
        fake.putRawForTest("p/a", byteArrayOf(2))
        fake.putRawForTest("p/a", byteArrayOf(3))
        fake.compactForTest(2)

        val page = assertInstanceOf(FortisScanResult.Page::class.java, fake.scanPrefix("p/", 10, 2, null))
        assertEquals(listOf<Byte>(2), page.entries.single().value.toList())
        assertEquals(FortisScanResult.RevisionCompacted(2), fake.scanPrefix("p/", 10, 1, null))
    }

    @Test
    fun test_compaction_does_not_break_get_or_submit() {
        val fake = FaithfulFortisKvFake()
        fake.putRawForTest("key", byteArrayOf(1))
        fake.putRawForTest("key", byteArrayOf(2))
        fake.putRawForTest("key", byteArrayOf(3))
        val floor = 2L
        fake.compactForTest(floor)

        assertEquals(byteArrayOf(3).toList(), (fake.getLinearizable("key") as FortisRead.Value).value.toList())
        val batch = FortisConditionalBatch("principal", "request", emptyList(),
            listOf(FortisMutation.Put("next", byteArrayOf(2))))
        val stored = assertInstanceOf(FortisSubmitResult.Stored::class.java, fake.submit(batch))
        assertEquals(FortisOutcome.Applied, stored.receipt.outcome)
    }

    @Test
    fun test_compact_rejects_floor_regression_and_log_index_overflow() {
        val fake = FaithfulFortisKvFake()
        repeat(3) { fake.putRawForTest("key", byteArrayOf(it.toByte())) }
        fake.compactForTest(2)

        assertThrows(IllegalArgumentException::class.java) { fake.compactForTest(1) }
        assertThrows(IllegalArgumentException::class.java) { fake.compactForTest(4) }
    }
}
