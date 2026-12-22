package app.pianomaster.score

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 附加信息。字段说明见 docs/score-format.md；读取时忽略不认识的字段。 */
@Serializable
data class PackageManifest(
    val format: Int = 1,
    val generator: String = "",
    val title: String = "",
    val composer: String = "",
    val createdAt: String = "",
    val source: PackageSource = PackageSource(),
    /** 原始照片或扫描页，按页序。 */
    val pages: List<PackagePage> = emptyList(),
    /** 音符 id → [页序号, x, y]，坐标为占页面宽高的比例。 */
    val positions: Map<String, List<Double>> = emptyMap(),
)

/** @param kind photo、musescore、musicxml、midi、builtin */
@Serializable
data class PackageSource(val kind: String = "", val name: String = "")

/** @param reviewed 识别结果是否已由人核对过 */
@Serializable
data class PackagePage(val file: String, val width: Int = 0, val height: Int = 0, val reviewed: Boolean = false)

/**
 * 与桌面端互通的曲谱文件：标准的压缩 MusicXML（.mxl），MuseScore 等软件可以直接打开。
 * 我们自己的附加信息放在 pianomaster/ 目录下，其他软件会忽略。
 */
object ScorePackage {
    const val EXTENSION = "mxl"
    const val MIME = "application/vnd.recordare.musicxml"
    const val MANIFEST = "pianomaster/manifest.json"
    private const val SCORE = "score.musicxml"
    private const val CONTAINER = "META-INF/container.xml"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun manifest(bytes: ByteArray): PackageManifest? {
        var found: PackageManifest? = null
        entries(bytes) { name, data ->
            if (name == MANIFEST) found = runCatching { json.decodeFromString(PackageManifest.serializer(), String(data(), Charsets.UTF_8)) }.getOrNull()
        }
        return found
    }

    /** 把任意来源的曲谱写成交换文件。[fingers] 非空时，这些推荐指法会作为普通标注写入。 */
    fun write(
        score: Score, manifest: PackageManifest, fingers: Map<String, Int> = emptyMap(), files: Map<String, ByteArray> = emptyMap(),
    ): ByteArray = zip(
        linkedMapOf(
            CONTAINER to container.toByteArray(),
            SCORE to stamp(score.engravingXml(fingers).toByteArray(), manifest.title, manifest.composer),
            MANIFEST to json.encodeToString(PackageManifest.serializer(), manifest).toByteArray(),
        ) + files,
    )

    /** 已经是交换文件时只更新曲名和作者，照片、位置等其余内容原样保留。 */
    fun retitle(bytes: ByteArray, title: String, composer: String): ByteArray {
        val old = manifest(bytes) ?: throw ScoreFormatException("不是本应用的曲谱文件")
        val all = LinkedHashMap<String, ByteArray>()
        entries(bytes) { name, data -> if (name != "mimetype") all[name] = data() }
        all[SCORE]?.let { all[SCORE] = stamp(it, title, composer) }
        all[MANIFEST] = json.encodeToString(PackageManifest.serializer(), old.copy(title = title, composer = composer)).toByteArray()
        return zip(all)
    }

    /** 交换文件里除曲谱和附加信息外的其他文件，如照片。 */
    fun extras(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        entries(bytes) { name, data -> if (name.startsWith("pianomaster/") && name != MANIFEST) out[name] = data() }
        return out
    }

    private val container = """<?xml version="1.0" encoding="UTF-8"?>
<container><rootfiles><rootfile full-path="$SCORE" media-type="application/vnd.recordare.musicxml+xml"/></rootfiles></container>
"""

    /** 在 MusicXML 里写上曲名、作者和乐器名，其他软件打开时才有标题。 */
    private fun stamp(xml: ByteArray, title: String, composer: String): ByteArray {
        val doc = Xml.parse(xml)
        val root = doc.documentElement
        fun el(name: String, text: String? = null) = doc.createElement(name).also { if (text != null) it.textContent = text }

        root.child("work")?.let(root::removeChild)
        root.insertBefore(el("work").also { it.appendChild(el("work-title", title)) }, root.firstChild)
        val id: Element = root.child("identification") ?: el("identification").also { root.insertBefore(it, root.child("defaults") ?: root.child("credit") ?: root.child("part-list")) }
        id.all("creator").filter { it.attr("type") == "composer" }.forEach(id::removeChild)
        if (composer.isNotBlank()) id.insertBefore(el("creator", composer).also { it.setAttribute("type", "composer") }, id.firstChild)
        if (id.firstChild == null) root.removeChild(id)
        root.child("part-list")?.all("score-part")?.forEach { p ->
            val name = p.child("part-name")
            if (name != null && name.textContent.isBlank()) name.textContent = "Piano"
        }
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + Xml.serialize(root)).toByteArray()
    }

    private fun zip(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            // MusicXML 规范：第一项是不压缩的 mimetype
            val mime = MIME.toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED; size = mime.size.toLong(); compressedSize = size; crc = CRC32().also { it.update(mime) }.value
            })
            z.write(mime); z.closeEntry()
            for ((name, data) in files) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun entries(bytes: ByteArray, each: (String, () -> ByteArray) -> Unit) {
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                each(e.name) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > ScoreImporter.MAX_BYTES * 4L) throw ScoreFormatException("压缩包解压后过大")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            }
        }
    }
}
