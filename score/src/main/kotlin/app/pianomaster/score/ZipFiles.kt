package app.pianomaster.score

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 交换文件用的 zip：第一项是不压缩的 mimetype。只在内存里读写，不按条目名落盘。 */
internal object ZipFiles {
    fun write(mime: String, files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            val m = mime.toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = m.size.toLong(); compressedSize = size; crc = CRC32().also { it.update(m) }.value })
            z.write(m); z.closeEntry()
            for ((name, data) in files) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
        }
        return out.toByteArray()
    }

    /** 逐项交给 [each]，需要内容时才解压。 */
    fun each(bytes: ByteArray, each: (String, () -> ByteArray) -> Unit) {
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
