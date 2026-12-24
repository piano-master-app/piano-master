package app.pianomaster.data

import app.pianomaster.Container
import app.pianomaster.score.Fingering
import app.pianomaster.score.PackageManifest
import app.pianomaster.score.PackageSource
import app.pianomaster.score.Score
import app.pianomaster.score.ScorePackage
import app.pianomaster.score.Timeline
import app.pianomaster.score.content.Songs
import java.time.Instant
import app.pianomaster.score.t

class ExportedScore(val fileName: String, val bytes: ByteArray)

/** 生成与桌面端互通的曲谱文件。较慢，放在后台线程调用。 */
fun Container.exportScore(id: String, withFingers: Boolean): ExportedScore {
    val item = library.items.value.firstOrNull { it.id == id }
    if (item == null) {
        val p = Songs.find(id) ?: error("找不到这首曲子")
        val score = p.build()
        val info = PackageManifest(generator = GENERATOR, title = p.title, composer = p.composer, createdAt = Instant.now().toString(), source = PackageSource("builtin", p.id))
        return ExportedScore(fileName(p.title), ScorePackage.write(score, info, suggested(score, withFingers)))
    }
    val original = library.bytes(item)
    val old = ScorePackage.manifest(original)
    // 本来就是交换文件，只改名字，照片和核对信息原样保留
    if (old != null && !withFingers) return ExportedScore(fileName(item.title), ScorePackage.retitle(original, item.title, item.composer))
    val score = library.load(item)
    val info = (old ?: PackageManifest(source = PackageSource(kindOf(item.file), ""))).copy(
        generator = GENERATOR, title = item.title, composer = item.composer, createdAt = Instant.now().toString(),
    )
    return ExportedScore(fileName(item.title), ScorePackage.write(score, info, suggested(score, withFingers), if (old != null) ScorePackage.extras(original) else emptyMap()))
}

internal const val GENERATOR = "Piano Master Android"

private fun suggested(score: Score, on: Boolean): Map<String, Int> {
    if (!on) return emptyMap()
    val t = Timeline.of(score)
    val fingers = Fingering.recommend(t)
    val out = HashMap<String, Int>()
    for (n in t.notes) if (n.finger == null) fingers[n.index]?.let { out.putIfAbsent(n.ids[0], it) }
    return out
}

private fun kindOf(file: String) = when (file.substringAfterLast('.').lowercase()) {
    "mscz", "mscx" -> "musescore"
    "mid", "midi" -> "midi"
    else -> "musicxml"
}

private fun fileName(title: String) = safeName(title, t("曲谱")) + "." + ScorePackage.EXTENSION
internal fun safeName(title: String, empty: String) = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(80).ifEmpty { empty }
