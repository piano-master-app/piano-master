package app.pianomaster.score

import app.pianomaster.score.content.CoursePack
import app.pianomaster.score.content.Songs
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 好的和坏的课包小样，两端核对用。 */
object CourseSamples {
    const val ID = "6f0d8a52-3c1b-4f7e-8a90-2b7c5d1e4f36"

    fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n).apply { time = 1_000_000_000_000 }); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private val twinkle = Songs.find("twinkle")!!.build().engravingXml.toByteArray()
    private val buns = Songs.find("buns")!!.build().engravingXml.toByteArray()

    private const val SCORES = """"scores":{"1":{"file":"scores/a.musicxml","title":"小星星","composer":"民歌"},"2":{"file":"scores/b.musicxml"}}"""
    private fun pack(json: String, a: ByteArray = twinkle) = zip("mimetype" to CoursePack.MIME.toByteArray(), "course.json" to json.toByteArray(), "scores/a.musicxml" to a, "scores/b.musicxml" to buns)
    private fun one(steps: String, id: String = "1") = """{"format":1,"id":"$ID","title":"小包","units":[{"lessons":[{"id":"$id","title":"第 1 课","steps":[$steps]}]}],$SCORES}"""
    private const val PLAY = """{"type":"play","title":"弹","score":"1"}"""

    val full = """{"format":1,"id":"$ID","title":"样例课包","author":"某人","about":"简介","credits":"公版","later":{"x":1},
      "units":[{"title":"第一章","lessons":[
        {"id":"1","title":"小星星","goal":"连贯","extra":true,"steps":[
          {"type":"info","title":"讲解","text":"甲\n\n乙","keys":[{"midi":60,"label":"1"},{"midi":48,"label":"5","hand":"LEFT"},{"midi":5}],"staff":[60,200,64],"picture":"POSTURE","checks":["放松"],"note":"保留"},
          {"type":"video","url":"x"},
          {"type":"play","title":"听","text":"听一遍","score":"1","mode":"LISTEN"},
          {"type":"play","title":"右手","score":"1","hands":["RIGHT"],"passPercent":85},
          {"type":"play","title":"后四小节","score":"1","mode":"TEMPO","speed":0.7,"measures":[9,12],"view":"BOTH"},
          {"type":"play","title":"太快","score":"1","mode":"TEMPO","speed":9,"passPercent":300,"measures":[4,2],"view":"??"},
          {"type":"play","title":"没有这份曲谱","score":"9"}]},
        {"id":"b.2_x-y","title":"基本功","steps":[
          {"type":"tryKeys","title":"按","text":"随便","count":900},{"type":"tryKeys","title":"按"},
          {"type":"findKeys","title":"找","prompts":[{"text":"D","midi":62,"anyOctave":true},{"text":"坏","midi":0},{"midi":61}]},{"type":"findKeys","title":"空","prompts":[]},
          {"type":"readNotes","title":"读","pool":[60,62,64],"count":4,"hints":true},{"type":"readNotes","title":"只有一个音","pool":[60,60]}]}]},
       {"title":"第二章","lessons":[{"id":"3","title":"热十字面包","steps":[{"type":"info","text":"看第 2 到 3 小节","score":"2","measures":[2,3]},{"type":"info","text":"没有这份曲谱","score":"9","measures":[1,1]},{"type":"play","score":"2","anyPitch":true}]}]}],$SCORES}"""

    val all: List<Pair<String, ByteArray>> = listOf(
        "完整" to pack(full),
        "不是压缩包" to "hello".toByteArray(),
        "没有课程内容" to zip("scores/a.musicxml" to twinkle),
        "截断" to pack(full).let { it.copyOf(it.size / 2) },
        "内容不是 JSON" to pack("{"),
        "缺少编号" to pack("""{"title":"甲","units":[]}"""),
        "版本太新" to pack(one(PLAY).replace("\"format\":1", "\"format\":2")),
        "编号不对" to pack(one(PLAY).replace(ID, "../../x")),
        "没有名称" to pack(one(PLAY).replace("小包", " ")),
        "没有课" to pack("""{"id":"$ID","title":"甲","units":[{"title":"空"}]}"""),
        "课的编号不对" to pack(one(PLAY, "a/b")),
        "课的编号重复" to pack("""{"id":"$ID","title":"甲","units":[{"lessons":[{"id":"1","title":"a","steps":[$PLAY]},{"id":"1","title":"b","steps":[$PLAY]}]}],$SCORES}"""),
        "缺少曲谱文件" to pack(one(PLAY).replace("scores/a.musicxml", "scores/zz.musicxml")),
        "曲谱不在曲谱目录" to pack(one(PLAY).replace("scores/a.musicxml", "course.json")),
        "只有不认识的步骤" to pack(one("""{"type":"video"}""")),
        "曲谱读不了" to pack(one(PLAY), "<score-partwise/>".toByteArray()),
        "小节超出" to pack(one("""{"type":"play","title":"弹","score":"1","measures":[90,95]}""")),
        "讲解的小节超出" to pack(one("""{"type":"info","text":"看","score":"1","measures":[90,95]},$PLAY""")),
        "那只手没有音" to pack(one("""{"type":"play","title":"左手","score":"2","hands":["LEFT"]}""")),
    )
}
