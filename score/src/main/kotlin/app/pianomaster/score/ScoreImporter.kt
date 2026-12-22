package app.pianomaster.score

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** 按内容（而不是扩展名）识别格式并导入。 */
object ScoreImporter {
    const val MAX_BYTES = 40 * 1024 * 1024

    fun import(bytes: ByteArray, fileName: String, partIndex: Int? = null): Score {
        val title = java.text.Normalizer.normalize(fileName, java.text.Normalizer.Form.NFC)
            .substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { "未命名曲谱" }
        return when {
            bytes.size > MAX_BYTES -> throw ScoreFormatException("文件太大")
            bytes.startsWith("MThd") -> MidiFile.parse(bytes, title)
            bytes.startsWith("PK") -> {
                val score = parseXml(unzip(bytes), title, partIndex)
                val info = ScorePackage.manifest(bytes)
                if (info == null || info.title.isBlank()) score else score.withInfo(info.title, info.composer)
            }
            else -> parseXml(bytes, title, partIndex)
        }
    }

    private fun parseXml(bytes: ByteArray, title: String, partIndex: Int?): Score {
        val head = decodeHead(bytes)
        return when {
            "<museScore" in head -> MuseScoreParser(title).parse(bytes, partIndex)
            "<score-partwise" in head || "<score-timewise" in head -> MusicXmlParser(title).parse(bytes, partIndex)
            else -> throw ScoreFormatException("无法识别的文件。支持 MuseScore（mscz、mscx）、MusicXML（mxl、musicxml）和 MIDI（mid）")
        }
    }

    private fun decodeHead(b: ByteArray): String {
        val n = minOf(b.size, 8192)
        val utf16 = n >= 2 && ((b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) || (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()))
        return String(b, 0, n, if (utf16) Charsets.UTF_16 else Charsets.UTF_8)
    }

    private fun unzip(bytes: ByteArray): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                val wanted = name.endsWith(".mscx") || name.endsWith(".xml") || name.endsWith(".musicxml")
                if (e.isDirectory || !wanted) continue
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    // 防止恶意压缩包解压后占满内存
                    if (total > MAX_BYTES * 2L) throw ScoreFormatException("压缩包解压后过大")
                    out.write(buf, 0, n)
                }
                entries[name] = out.toByteArray()
            }
        }
        // mscz：主曲谱在根目录，Excerpts/ 下的是分谱
        entries.entries.firstOrNull { it.key.endsWith(".mscx") && '/' !in it.key }?.let { return it.value }
        entries.entries.firstOrNull { it.key.endsWith(".mscx") }?.let { return it.value }
        // mxl：container.xml 指明主文件
        val root = entries["META-INF/container.xml"]?.let { c ->
            Regex("full-path=\"([^\"]+)\"").find(String(c, Charsets.UTF_8))?.groupValues?.get(1)
        }
        return entries[root] ?: entries.entries.firstOrNull { !it.key.startsWith("META-INF") }?.value
            ?: throw ScoreFormatException("压缩包里没有找到曲谱")
    }

    private fun ByteArray.startsWith(s: String) = size >= s.length && s.indices.all { this[it] == s[it].code.toByte() }
}
