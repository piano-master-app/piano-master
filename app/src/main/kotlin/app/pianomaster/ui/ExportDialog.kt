package app.pianomaster.ui

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.pianomaster.Container
import app.pianomaster.data.ExportedScore
import app.pianomaster.data.exportScore
import app.pianomaster.score.ScorePackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ExportDialog(app: Container, id: String, title: String, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fingers by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf<ExportedScore?>(null) }

    fun run(block: suspend () -> Unit) {
        busy = true; message = null
        scope.launch {
            try { block() } catch (e: Exception) { android.util.Log.e("Export", title, e); message = "导出失败：${e.message ?: e.javaClass.simpleName}" }
            busy = false
        }
    }
    suspend fun build() = withContext(Dispatchers.Default) { app.exportScore(id, fingers) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = ready
        if (uri != null && file != null) run {
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(file.bytes) } }
            message = "已保存"
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("导出“$title”") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("保存为标准的 mxl 文件，可以在 MuseScore 里打开，也可以再导入本应用。", color = Palette.Muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("写入推荐指法")
                        Text("之后会和原有标注一样显示。", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(fingers, { fingers = it }, enabled = !busy)
                }
                message?.let { Text(it, color = if (it.startsWith("已")) Palette.Ok else Palette.Bad) }
            }
        },
        confirmButton = {
            Button({ run { ready = build(); saver.launch(ready!!.fileName) } }, enabled = !busy) { Text("保存到文件") }
        },
        dismissButton = {
            TextButton(close) { Text("关闭") }
            OutlinedButton({
                run {
                    val file = build()
                    val uri = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
                        FileProvider.getUriForFile(context, context.packageName + ".files", File(dir, file.fileName).apply { writeBytes(file.bytes) })
                    }
                    val send = Intent(Intent.ACTION_SEND).setType(ScorePackage.MIME).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(file.fileName, uri)
                    context.startActivity(Intent.createChooser(send, null))
                }
            }, enabled = !busy) { Text("分享") }
        },
    )
}
