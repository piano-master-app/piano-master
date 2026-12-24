package app.pianomaster

import app.pianomaster.data.Courses
import android.app.Application
import android.content.Context
import app.pianomaster.audio.PianoSynth
import app.pianomaster.data.JsonStore
import app.pianomaster.data.Library
import app.pianomaster.data.MacLink
import app.pianomaster.data.Progress
import app.pianomaster.data.Settings
import app.pianomaster.midi.MidiHub
import app.pianomaster.practice.ScoreEngraver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import android.content.res.Resources
import app.pianomaster.score.Lang

/** 全应用共用的对象。规模不大，手动组装即可。 */
class Container(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val synth = PianoSynth(context)
    val midi = MidiHub(context)
    val library = Library(File(context.filesDir, "scores"), scope)
    val progress = JsonStore(File(context.filesDir, "progress.json"), Progress.serializer(), Progress(), scope)
    val settings = JsonStore(File(context.filesDir, "settings.json"), Settings.serializer(), Settings(), scope)
    val courses = Courses(library, scope)
    val mac = MacLink(context, scope, library, progress, settings)
    val engraver by lazy { ScoreEngraver(context) }

    init {
        useLanguage()
        midi.start()
        scope.launch { settings.state.collect { synth.volume = it.volume; synth.clickVolume = it.clickVolume } }
    }

    /** 按设置里选的语言，没选就跟随系统。返回有没有变。 */
    fun useLanguage(): Boolean {
        val system = Resources.getSystem().configuration.locales
        val before = Lang.code
        Lang.use(settings.value.language ?: Lang.pick(List(system.size()) { system[it].language }))
        return Lang.code != before
    }
}

class PianoApp : Application() {
    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        container = Container(this)
    }
}
