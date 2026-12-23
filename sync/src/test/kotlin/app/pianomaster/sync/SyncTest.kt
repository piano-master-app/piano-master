package app.pianomaster.sync

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import javax.crypto.Cipher

@Serializable
class MergeCase(val a: SyncState, val b: SyncState, val merged: SyncState)

@Serializable
class CryptoCase(val idC: String, val idS: String, val pubC: String, val pubS: String, val nonceC: String, val nonceS: String, val shared: String, val pairKey: String, val code: String, val proof: String, val sealed: List<String>)

class SyncTest {
    private val devices = listOf("pad", "mac")

    private fun random(r: Random): SyncState {
        fun at() = 1000L + r.nextInt(6)
        fun <V> some(keys: List<String>, v: () -> V) = keys.filter { r.nextBoolean() }.associateWith { v() }
        return SyncState(
            some(listOf("i1", "i2", "i3")) { val gone = r.nextInt(4) == 0; ItemRecord("曲${r.nextInt(3)}", "", if (gone) "" else "sha${r.nextInt(3)}", "mxl", updatedAt = at(), deleted = gone) },
            ProgressState(
                some(listOf("2026-12-22", "2026-12-23")) { some(devices) { r.nextInt(9) * 1000L } },
                some(listOf("p1", "p2")) {
                    val all = r.nextInt(5) == 0
                    PieceState(r.nextInt(101), listOf(0.5, 0.75, 1.0, 1.25)[r.nextInt(4)], some(devices) { r.nextInt(9) * 1000L }, at(), some(listOf("0", "1", "2")) { r.nextInt(101) },
                        listOf(0.5, 1.0)[r.nextInt(2)], some(listOf("s0", "s1", "s2")) { r.nextInt(101) }, if (all) "" else listOf("右手", "左手")[r.nextInt(2)], all)
                },
                some(listOf("l1", "l2")) { LessonState(listOf(null, 0, 1)[r.nextInt(3)], listOf(null, 20000L)[r.nextInt(2)], r.nextInt(3), at(), r.nextInt(5), at()) },
                if (r.nextBoolean()) null else PlanState(20000L + r.nextInt(2), "ZERO/${15 + 5 * r.nextInt(2)}", at(), List(1 + r.nextInt(2)) { JsonPrimitive("项$it") }, some(listOf("A", "B", "C")) { 0 }.keys.toList()),
            ),
            SharedSettings(some(listOf("level", "naming")) { "v${r.nextInt(3)}" }, at()),
        )
    }

    /** 顺序无关、重复合并不变：这样两台设备无论谁先同步，最后都一样。 */
    @Test
    fun mergeConverges() {
        val r = Random(3)
        repeat(3000) {
            val a = random(r); val b = random(r); val m = a.merge(b)
            assertEquals(m, b.merge(a))
            assertEquals(m, m.merge(a)); assertEquals(m, b.merge(m)); assertEquals(m, m.merge(m))
        }
    }

    @Test
    fun practiceTimeAddsUpAcrossDevices() {
        val pad = ProgressState(mapOf("d" to mapOf("pad" to 600_000L)))
        val mac = ProgressState(mapOf("d" to mapOf("mac" to 300_000L, "pad" to 200_000L)))
        assertEquals(mapOf("pad" to 600_000L, "mac" to 300_000L), pad.merge(mac).days["d"])
    }

    @Test
    fun deletionIsNotUndoneByOldCopy() {
        val old = SyncState(mapOf("x" to ItemRecord("曲", sha = "s", updatedAt = 5)))
        val gone = SyncState(mapOf("x" to ItemRecord("曲", updatedAt = 6, deleted = true)))
        assertTrue(old.merge(gone).items["x"]!!.deleted)
    }

    @Test
    fun finishedLessonIsNotUndoneByOpeningItElsewhere() {
        val done = LessonState(1, 20000, 0, markedAt = 10)
        val opened = LessonState(step = 3, stepAt = 12)
        val m = done.merge(opened)
        assertEquals(1, m.value); assertEquals(3, m.currentStep)
        assertEquals("学完之后，旧的停留位置要清掉", 0, done.copy(markedAt = 20).merge(opened).currentStep)
    }

    @Test
    fun handshakeSecretsAgree() {
        val c = Crypto.keyPair(); val s = Crypto.keyPair()
        assertArrayEquals(Crypto.agree(c, Crypto.encode(s)), Crypto.agree(s, Crypto.encode(c)))
        val bad = Crypto.encode(s).also { it[40] = (it[40] + 1).toByte() }
        assertThrows(SyncException::class.java) { Crypto.agree(c, bad) }
        // RFC 5869 测试 1，取前 32 字节
        val okm = Crypto.hmac(Crypto.hmac(ByteArray(13) { it.toByte() }, ByteArray(22) { 0x0b }), ByteArray(10) { (0xf0 + it).toByte() }, byteArrayOf(1))
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf", Crypto.hex(okm))
    }

    @Test
    fun tamperedOrReplayedFrameIsRejected() {
        val k = Crypto.nonce(); val seal = Sealer(k, Cipher.ENCRYPT_MODE); val open = Sealer(k, Cipher.DECRYPT_MODE)
        val a = seal.apply("一".toByteArray()); val b = seal.apply("一".toByteArray())
        assertFalse(a.contentEquals(b))
        assertEquals("一", String(open.apply(a)))
        assertThrows(Exception::class.java) { open.apply(a) }
        assertThrows(Exception::class.java) { Sealer(k, Cipher.DECRYPT_MODE).apply(a.also { it[0] = (it[0] + 1).toByte() }) }
    }

    /** 与 Mac 端共用的数据：合并结果和密码学结果都要逐字相同。 */
    @Test
    fun sharedVectors() {
        val dir = File(System.getProperty("vectors"))
        val merges = File(dir, "merge.json"); val crypto = File(dir, "crypto.json")
        if (System.getProperty("writeVectors") != null) {
            val r = Random(11)
            merges.writeText(syncJson.encodeToString(ListSerializer(MergeCase.serializer()), List(60) { val a = random(r); val b = random(r); MergeCase(a, b, a.merge(b)) }))
            crypto.writeText(syncJson.encodeToString(ListSerializer(CryptoCase.serializer()), List(4) { i ->
                val c = Crypto.keyPair(); val s = Crypto.keyPair(); val nc = Crypto.nonce(); val ns = Crypto.nonce()
                val t = Transcript("pm-pair-1", "平板$i", "mac-$i", Crypto.encode(c), Crypto.encode(s), nc, ns)
                val shared = Crypto.agree(c, Crypto.encode(s)); val key = Crypto.hkdf(shared, t.hash, "pair"); val seal = Sealer(key, Cipher.ENCRYPT_MODE)
                CryptoCase("平板$i", "mac-$i", Crypto.hex(Crypto.encode(c)), Crypto.hex(Crypto.encode(s)), Crypto.hex(nc), Crypto.hex(ns), Crypto.hex(shared), Crypto.hex(key), t.code, Crypto.hex(t.proof(key, "client")), listOf("你好", "第二帧").map { Crypto.hex(seal.apply(it.toByteArray())) })
            }))
        }
        for (m in syncJson.decodeFromString(ListSerializer(MergeCase.serializer()), merges.readText())) assertEquals(m.merged, m.a.merge(m.b))
        fun un(h: String) = ByteArray(h.length / 2) { h.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        for (c in syncJson.decodeFromString(ListSerializer(CryptoCase.serializer()), crypto.readText())) {
            val t = Transcript("pm-pair-1", c.idC, c.idS, un(c.pubC), un(c.pubS), un(c.nonceC), un(c.nonceS))
            val key = Crypto.hkdf(un(c.shared), t.hash, "pair")
            assertEquals(c.pairKey, Crypto.hex(key)); assertEquals(c.code, t.code); assertEquals(c.proof, Crypto.hex(t.proof(key, "client")))
            val open = Sealer(key, Cipher.DECRYPT_MODE)
            assertEquals(listOf("你好", "第二帧"), c.sealed.map { String(open.apply(un(it))) })
        }
    }
}
