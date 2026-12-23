package app.pianomaster.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.Socket
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 与真正的 Mac 端对接。先运行 piano-master-mac 的 scripts/synctest.sh，由它启动服务并带上参数来跑这个测试。 */
class InteropTest {
    private val port = System.getProperty("syncPort")?.toInt()
    private fun wire() = Wire(Socket("127.0.0.1", port!!))
    private val me = "test-pad-" + UUID.randomUUID()

    private fun pair(id: String = me): Paired {
        val p = Pairing.start(wire(), id, "测试平板")
        assertTrue(p.code.matches(Regex("\\d{6}")))
        return p.confirm()
    }

    @Test
    fun wholeFlow() {
        assumeTrue("没有指定端口", port != null)
        assertEquals("unknownDevice", assertThrows(SyncException::class.java) { Session.open(wire(), me, Paired("x", "x", ByteArray(32))) }.code)
        val mac = pair()
        val events = LinkedBlockingQueue<Pair<String, JsonObject>>()
        val s = Session.open(wire(), me, mac) { e, b -> events.add(e to b) }.also { it.start() }

        // 曲谱和进度传过去，再原样取回
        val file = "第一份曲谱".toByteArray(); val sha = Crypto.hex(Crypto.sha256(file)); val item = UUID.randomUUID().toString()
        val state = SyncState(mapOf(item to ItemRecord("小星星", "民歌", sha, "mscz", 2, 30, 12, addedAt = 5, updatedAt = 5)), ProgressState(mapOf("2026-12-23" to mapOf(me to 60_000L))), SharedSettings(mapOf("level" to "ZERO"), 7))
        val (merged, want) = s.sync(state)
        assertEquals(listOf(sha), want.filter { it == sha })
        assertEquals(state.items[item], merged.items[item]); assertEquals(60_000L, merged.progress.days["2026-12-23"]!![me])
        s.put(sha, file)
        assertTrue("传过的不再要", sha !in s.sync(state).second)
        assertArrayEquals(file, s.get(sha))
        assertThrows(SyncException::class.java) { s.put(sha, "被改过".toByteArray()) }
        assertThrows(SyncException::class.java) { s.get("0".repeat(64)) }

        // 第二台平板改名、删除，第一台要收到通知
        val other = "test-pad-2-" + UUID.randomUUID(); val s2 = Session.open(wire(), other, pair(other)).also { it.start() }
        events.clear()
        s2.sync(SyncState(mapOf(item to state.items[item]!!.copy(title = "", sha = "", updatedAt = 9, deleted = true))))
        assertEquals("changed", events.poll(5, TimeUnit.SECONDS)?.first)
        assertTrue("旧记录不能让已删除的曲谱复活", s.sync(state).first.items[item]!!.deleted)

        // 同时发出多个请求，回复不能串
        val many = (1..20).map { i -> val d = ByteArray(200_000) { (it * i).toByte() }; Crypto.hex(Crypto.sha256(d)) to d }
        many.map { (h, d) -> Thread { s.put(h, d) }.apply { start() } }.forEach { it.join() }

        recognize(s, events)
        s.close(); s2.close()
        // 密钥不对的一方进不来
        assertEquals("badProof", assertThrows(SyncException::class.java) { Session.open(wire(), me, Paired(mac.id, mac.name, ByteArray(32))) }.code)
    }

    private fun recognize(s: Session, events: LinkedBlockingQueue<Pair<String, JsonObject>>) {
        val photo = System.getProperty("syncPhoto")?.let { File(it).readBytes() } ?: return
        val sha = Crypto.hex(Crypto.sha256(photo)); val job = UUID.randomUUID().toString()
        fun request(j: String, h: String) = buildJsonObject { put("job", j); put("name", "测试照片"); putJsonArray("pages") { addJsonObject { put("sha", h) } } }
        assertThrows("照片没传就识别要报错", SyncException::class.java) { s.call("recognize", request(UUID.randomUUID().toString(), "1".repeat(64))) }
        s.put(sha, photo)
        s.call("recognize", request(job, sha))
        s.call("recognize", request(job, sha)) // 重复发送不会识别两次
        val stages = LinkedHashSet<String>()
        while (true) {
            val (name, b) = events.poll(40, TimeUnit.SECONDS) ?: throw IOException("等不到识别结果，经过的步骤：$stages")
            if (name != "job" || b["job"]?.jsonPrimitive?.content != job) continue
            stages += b["stage"]!!.jsonPrimitive.content
            when (b["state"]!!.jsonPrimitive.content) { "failed" -> throw AssertionError(b["error"].toString()); "done" -> break }
        }
        val record = s.sync(SyncState()).first.items[job]!!
        println("识别经过 $stages → ${record.title}，${record.measures} 小节，${record.seconds} 秒")
        assertEquals("mxl", record.ext); assertTrue(record.measures > 0)
        File(System.getProperty("java.io.tmpdir"), "pm-interop.mxl").writeBytes(s.get(record.sha))
    }

    @Test
    fun rejectsGarbage() {
        assumeTrue("没有指定端口", port != null)
        // 乱七八糟的数据、过大的长度，都只断开这一个连接
        for (junk in listOf("GET / HTTP/1.1\r\n\r\n".toByteArray(), byteArrayOf(127, -1, -1, -1))) Socket("127.0.0.1", port!!).use {
            it.getOutputStream().write(junk); it.soTimeout = 5000
            // 正常关闭或被重置都算断开；超时说明对方还在等，不对
            try { it.getInputStream().readBytes() } catch (e: java.net.SocketTimeoutException) { throw e } catch (_: IOException) {}
        }
        val w = wire(); w.send { put("v", 9) }
        assertEquals("version", assertThrows(SyncException::class.java) { w.receive() }.code)
        pair("after-garbage")
    }
}
