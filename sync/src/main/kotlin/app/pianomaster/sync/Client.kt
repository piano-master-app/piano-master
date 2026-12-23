package app.pianomaster.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher

const val MAX_FRAME = 64 shl 20

/** 配对成功后要保存的内容。 */
class Paired(val id: String, val name: String, val key: ByteArray)

/** 平板这一侧的连接。都是阻塞调用，放在后台线程用。 */
class Wire(private val socket: Socket) : Closeable {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()

    init { socket.tcpNoDelay = true; socket.keepAlive = true }

    fun timeout(ms: Int) { socket.soTimeout = ms }

    fun write(data: ByteArray) = synchronized(output) {
        if (data.size > MAX_FRAME) throw SyncException("tooLarge", "内容太大")
        output.write(Crypto.int(data.size)); output.write(data); output.flush()
    }

    fun read(limit: Int = MAX_FRAME): ByteArray {
        val n = input.readInt()
        if (n < 0 || n > limit) throw SyncException("badFrame", "收到的数据不完整")
        return ByteArray(n).also(input::readFully)
    }

    fun send(build: JsonObjectBuilder.() -> Unit) = write(buildJsonObject(build).toString().toByteArray())

    fun receive(): JsonObject {
        val o = runCatching { syncJson.parseToJsonElement(String(read(16_384))).jsonObject }.getOrElse { if (it is IOException) throw it; throw SyncException("badFrame", "收到的内容读不懂") }
        o["error"]?.let { val c = it.jsonPrimitive.contentOrNull.orEmpty(); throw SyncException(c, explain(c)) }
        return o
    }

    override fun close() = socket.close()

    private fun explain(code: String) = when (code) {
        "rejected" -> "Mac 上取消了配对"
        "notPairing" -> "请先在 Mac 上打开配对窗口"
        "busy" -> "Mac 正在和另一台设备配对"
        "unknownDevice" -> "Mac 上没有这台平板的配对，请重新配对"
        "version" -> "两边的版本不一致，请都更新到最新版"
        else -> "连接被拒绝（$code）"
    }
}

private val b64 = Base64.getEncoder()
private fun ByteArray.b64() = b64.encodeToString(this)
private fun JsonObject.bytes(k: String) = runCatching { Base64.getDecoder().decode(this[k]!!.jsonPrimitive.content) }.getOrElse { throw SyncException("badFrame", "收到的内容不完整") }
private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: throw SyncException("badFrame", "收到的内容不完整")

/** 设备名来自对方，只当普通文字显示。 */
fun tidyName(s: String) = s.filter { !it.isISOControl() }.trim().take(40).ifEmpty { "未命名设备" }

/** 配对进行到一半：核对码已经算出，等用户确认。 */
class Pairing private constructor(private val wire: Wire, val peerName: String, private val peerId: String, private val key: ByteArray, private val t: Transcript) {
    val code get() = t.code

    /** 用户在平板上点了“一致”。等 Mac 那边也确认，最多两分钟。 */
    fun confirm(): Paired {
        wire.send { put("confirm", t.proof(key, "client").b64()) }
        wire.timeout(120_000)
        val reply = wire.receive()
        if (!Crypto.same(reply.bytes("confirm"), t.proof(key, "server"))) throw SyncException("badProof", "验证失败，配对没有完成")
        wire.close()
        return Paired(peerId, peerName, key)
    }

    fun reject() { runCatching { wire.send { put("error", "rejected") } }; wire.close() }

    companion object {
        fun start(wire: Wire, id: String, name: String): Pairing {
            wire.timeout(15_000)
            val pair = Crypto.keyPair(); val pub = Crypto.encode(pair); val nonce = Crypto.nonce()
            wire.send { put("v", 1); put("mode", "pair"); put("id", id); put("name", name); put("commit", Crypto.sha256(pub, nonce).b64()) }
            val hello = wire.receive()
            val theirs = hello.bytes("pub"); val theirNonce = hello.bytes("nonce"); val peer = hello.text("id")
            val shared = Crypto.agree(pair, theirs)
            wire.send { put("pub", pub.b64()); put("nonce", nonce.b64()) }
            val t = Transcript("pm-pair-1", id, peer, pub, theirs, nonce, theirNonce)
            return Pairing(wire, tidyName(hello.text("name")), peer, Crypto.hkdf(shared, t.hash, "pair"), t)
        }
    }
}

class Reply(val body: JsonElement?, val blob: ByteArray)

/** 已验证并加密的连接。请求可以并发，回复按编号对应。 */
class Session private constructor(private val wire: Wire, sendKey: ByteArray, receiveKey: ByteArray, private val onEvent: (String, JsonObject) -> Unit) : Closeable {
    private val seal = Sealer(sendKey, Cipher.ENCRYPT_MODE)
    private val open = Sealer(receiveKey, Cipher.DECRYPT_MODE)
    private val waiting = ConcurrentHashMap<Int, CompletableFuture<Reply>>()
    private val next = AtomicInteger()
    @Volatile var closed = false
        private set
    var onClose: () -> Unit = {}

    private val reader = Thread({ listen() }, "sync-reader").apply { isDaemon = true }

    fun start() = reader.start()

    private fun write(json: String, blob: ByteArray) {
        val j = json.toByteArray()
        // 加密用的计数必须和发送次序一致
        synchronized(seal) { wire.write(seal.apply(Crypto.int(j.size) + j + blob)) }
    }

    private fun listen() {
        val reason = runCatching {
            while (true) {
                val plain = open.apply(wire.read())
                val n = java.nio.ByteBuffer.wrap(plain).int
                if (n < 0 || n > plain.size - 4) throw SyncException("badFrame", "收到的数据不完整")
                val o = syncJson.parseToJsonElement(String(plain, 4, n)).jsonObject
                val event = o["event"]?.jsonPrimitive?.contentOrNull
                if (event != null) { onEvent(event, o["body"]?.jsonObject ?: JsonObject(emptyMap())); continue }
                val f = waiting.remove(o["id"]!!.jsonPrimitive.int) ?: continue
                if (o["ok"]?.jsonPrimitive?.contentOrNull == "true") f.complete(Reply(o["body"], plain.copyOfRange(4 + n, plain.size)))
                else f.completeExceptionally(SyncException("failed", o["error"]?.jsonPrimitive?.contentOrNull ?: "Mac 没有完成这个请求"))
            }
        }.exceptionOrNull()
        closed = true
        wire.close()
        waiting.values.forEach { it.completeExceptionally(IOException("连接断开", reason)) }
        waiting.clear()
        onClose()
    }

    fun call(op: String, body: JsonElement, blob: ByteArray = ByteArray(0), seconds: Long = 60): Reply {
        val id = next.incrementAndGet(); val f = CompletableFuture<Reply>()
        waiting[id] = f
        if (closed) throw IOException("连接断开")
        try {
            write(buildJsonObject { put("id", id); put("op", op); put("body", body) }.toString(), blob)
            return f.get(seconds, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } catch (e: TimeoutException) { throw IOException("Mac 没有回应", e) } finally { waiting.remove(id) }
    }

    /** 交换并合并状态；返回合并结果和 Mac 缺少的文件。 */
    fun sync(state: SyncState): Pair<SyncState, List<String>> {
        val b = call("sync", syncJson.encodeToJsonElement(state)).body!!.jsonObject
        return syncJson.decodeFromJsonElement<SyncState>(b["state"]!!) to b["want"]!!.jsonArray.map { it.jsonPrimitive.content }
    }

    fun get(sha: String): ByteArray {
        val data = call("get", buildJsonObject { put("sha", sha) }, seconds = 120).blob
        if (Crypto.hex(Crypto.sha256(data)) != sha) throw SyncException("badFile", "收到的文件不完整")
        return data
    }

    fun put(sha: String, data: ByteArray) { call("put", buildJsonObject { put("sha", sha) }, data, 120) }

    override fun close() = wire.close()

    companion object {
        fun open(wire: Wire, id: String, peer: Paired, onEvent: (String, JsonObject) -> Unit = { _, _ -> }): Session {
            wire.timeout(10_000)
            val pair = Crypto.keyPair(); val pub = Crypto.encode(pair); val nonce = Crypto.nonce()
            wire.send { put("v", 1); put("mode", "session"); put("id", id); put("pub", pub.b64()); put("nonce", nonce.b64()) }
            val r = wire.receive()
            val theirs = r.bytes("pub")
            val t = Transcript("pm-session-1", id, peer.id, pub, theirs, nonce, r.bytes("nonce"))
            if (!Crypto.same(r.bytes("mac"), t.proof(peer.key, "server"))) throw SyncException("badProof", "这不是已配对的那台 Mac")
            val secret = Crypto.agree(pair, theirs) + peer.key
            wire.send { put("mac", t.proof(peer.key, "client").b64()) }
            wire.timeout(0)
            return Session(wire, Crypto.hkdf(secret, t.hash, "c2s"), Crypto.hkdf(secret, t.hash, "s2c"), onEvent)
        }
    }
}
