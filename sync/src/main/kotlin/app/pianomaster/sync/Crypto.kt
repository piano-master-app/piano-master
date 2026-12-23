package app.pianomaster.sync

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SyncException(val code: String, message: String) : Exception(message)

/** 只用平台自带的标准算法：P-256、HKDF-SHA256、AES-256-GCM。 */
object Crypto {
    private val random = SecureRandom()
    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    fun nonce() = ByteArray(32).also(random::nextBytes)

    fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    fun encode(pair: KeyPair): ByteArray {
        val w = (pair.public as ECPublicKey).w
        return byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)
    }

    private fun fixed(n: BigInteger): ByteArray {
        val b = n.toByteArray()
        return if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b
    }

    fun agree(mine: KeyPair, theirs: ByteArray): ByteArray {
        if (theirs.size != 65 || theirs[0] != 4.toByte()) throw SyncException("badKey", "对方的公钥格式不对")
        val x = BigInteger(1, theirs.copyOfRange(1, 33))
        val y = BigInteger(1, theirs.copyOfRange(33, 65))
        // 平台不检查点是否在曲线上，必须自己查，否则可能泄露私钥
        val p = (curve.curve.field as ECFieldFp).p
        val right = (x.pow(3) + curve.curve.a * x + curve.curve.b).mod(p)
        if (x >= p || y >= p || y.modPow(BigInteger.TWO, p) != right) throw SyncException("badKey", "对方的公钥无效")
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
        return KeyAgreement.getInstance("ECDH").apply { init(mine.private); doPhase(key, true) }.generateSecret()
    }

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").apply { parts.forEach(::update) }.digest()

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach(::update) }.doFinal()

    /** RFC 5869，只需要 32 字节，展开一轮即可。 */
    fun hkdf(input: ByteArray, salt: ByteArray, info: String): ByteArray = hmac(hmac(salt, input), info.toByteArray(), byteArrayOf(1))

    fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun str(s: String): ByteArray { val b = s.toByteArray(); return int(b.size) + b }

    fun int(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/** 一个方向的加密或解密，计数器保证同一个 nonce 不会用两次。 */
class Sealer(key: ByteArray, private val mode: Int) {
    private val key = SecretKeySpec(key, "AES")
    private var count = 0L

    fun apply(data: ByteArray): ByteArray {
        val iv = ByteArray(12)
        for (i in 0 until 8) iv[4 + i] = (count ushr (56 - 8 * i)).toByte()
        count++
        return Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, key, GCMParameterSpec(128, iv)); doFinal(data) }
    }
}

/** 双方都算得出来的握手结果。 */
class Transcript(label: String, idC: String, idS: String, pubC: ByteArray, pubS: ByteArray, nonceC: ByteArray, nonceS: ByteArray) {
    val hash = Crypto.sha256(label.toByteArray(), Crypto.str(idC), Crypto.str(idS), pubC, pubS, nonceC, nonceS)
    val code: String get() {
        val b = Crypto.sha256("pm-code-1".toByteArray(), hash)
        val n = ((b[0].toLong() and 255) shl 24) or ((b[1].toLong() and 255) shl 16) or ((b[2].toLong() and 255) shl 8) or (b[3].toLong() and 255)
        return "%06d".format(n % 1_000_000)
    }
    fun proof(key: ByteArray, side: String) = Crypto.hmac(key, side.toByteArray(), hash)
}
