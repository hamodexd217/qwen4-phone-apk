package ai.offgrid.qwen4phone

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val Ink = Color(0xFF10131B)
private val Panel = Color(0xFF1A202B)
private val Accent = Color(0xFF9BE7C4)
private val Muted = Color(0xFF9AA6B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { QwenPhoneApp() }
    }
}

private data class ChatMessage(val role: String, val content: String)
private data class PickedModelFile(val uri: Uri, val name: String, val size: Long)

private fun queryFileInfo(context: Context, uri: Uri): PickedModelFile {
    var name = "model.gguf"
    var size = -1L
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
        }
    }
    return PickedModelFile(uri, name, size)
}

private suspend fun copyUriToFile(context: Context, source: Uri, destination: File) {
    withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(source)?.use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.fd.sync()
            }
        } ?: error("Android could not open the selected file")
    }
}

@Composable
private fun QwenPhoneApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }

    var engine by remember { mutableStateOf<InferenceEngine?>(null) }
    var engineReady by remember { mutableStateOf(false) }
    var modelLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Initializing native llama.cpp engine…") }
    var modelLabel by remember { mutableStateOf("No model loaded") }

    LaunchedEffect(Unit) {
        try {
            val instance = withContext(Dispatchers.IO) {
                AiChat.getInferenceEngine(context.applicationContext)
            }
            engine = instance
            when (val state = instance.state.first {
                it is InferenceEngine.State.Initialized || it is InferenceEngine.State.Error
            }) {
                is InferenceEngine.State.Error -> status = "Engine initialization failed: ${state.exception.message}"
                else -> {
                    engineReady = true
                    status = "Native engine ready · llama.cpp v1.1.1"
                }
            }
        } catch (error: Throwable) {
            status = "Native engine error: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                busy = true
                modelLoaded = false
                try {
                    val selected = withContext(Dispatchers.IO) {
                        uris.map { queryFileInfo(context, it) }.sortedBy { it.name }
                    }
                    require(selected.size == 2) {
                        "Select both GGUF shard files together. Selected: ${selected.size}"
                    }
                    val first = selected[0]
                    val second = selected[1]
                    require(first.name.contains("00001-of-00002") && second.name.contains("00002-of-00002")) {
                        "The selected files do not look like shard 1 and shard 2. Keep their original filenames."
                    }
                    require(first.name.endsWith(".gguf", true) && second.name.endsWith(".gguf", true)) {
                        "Both selected files must be GGUF files."
                    }

                    val knownTotal = selected.sumOf { it.size.coerceAtLeast(0L) }
                    val free = StatFs(context.filesDir.absolutePath).availableBytes
                    require(knownTotal <= 0L || free > knownTotal + 512L * 1024L * 1024L) {
                        "Not enough free app storage to copy both shards. Free space: ${free / (1024L * 1024L * 1024L)} GB"
                    }

                    val modelDir = File(context.filesDir, "models").apply { mkdirs() }
                    val firstFile = File(modelDir, first.name)
                    val secondFile = File(modelDir, second.name)

                    status = "Copying shard 1/2…"
                    if (!firstFile.exists() || (first.size > 0L && firstFile.length() != first.size)) {
                        firstFile.delete()
                        copyUriToFile(context, first.uri, firstFile)
                    }
                    status = "Copying shard 2/2…"
                    if (!secondFile.exists() || (second.size > 0L && secondFile.length() != second.size)) {
                        secondFile.delete()
                        copyUriToFile(context, second.uri, secondFile)
                    }

                    status = "Loading Qwen4 from shard 1…"
                    withContext(Dispatchers.IO) {
                        engine?.loadModel(firstFile.absolutePath) ?: error("Native engine is not ready")
                    }
                    modelLoaded = true
                    modelLabel = "Qwen4-35B-A3B · UD-Q4_K_M · 2 GGUF shards"
                    status = "Model loaded · running locally on this device"
                } catch (error: Throwable) {
                    status = "Model import/load failed: ${error.message ?: error.javaClass.simpleName}"
                } finally {
                    busy = false
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            background = Ink,
            surface = Panel,
            primary = Accent,
            onBackground = Color.White,
            onSurface = Color.White
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("QWEN4 PHONE", color = Accent, fontWeight = FontWeight.Bold)
                        Text("Native on-device inference · llama.cpp", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Surface(
                        color = if (engineReady) Color(0xFF183B30) else Color(0xFF3A2B25),
                        shape = CircleShape
                    ) {
                        Text(
                            if (engineReady) "ENGINE READY" else "STARTING",
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Text("LOCAL MODEL", color = Accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                        Text(modelLabel, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                        Button(
                            onClick = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) },
                            enabled = engineReady && !busy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                        ) {
                            Text(if (modelLoaded) "Replace GGUF model (select both shards)" else "Import GGUF model · select both shards")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (busy) CircularProgressIndicator(Modifier.size(17.dp), color = Accent, strokeWidth = 2.dp)
                            Text(status, color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "The two selected files are copied into app storage. Keep their original names; the engine loads shard 1 and discovers shard 2.",
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("CHAT", color = Accent, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { messages.clear() }) { Text("Clear chat", color = Muted) }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(if (modelLoaded) "Qwen4 is ready." else "Import your two GGUF shards to begin.", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text("Inference runs locally through the native llama.cpp engine. No server URL is needed.", color = Muted)
                                }
                            }
                        }
                    }
                    items(messages) { message ->
                        val isUser = message.role == "user"
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                            Card(
                                modifier = Modifier.fillMaxWidth(0.9f),
                                colors = CardDefaults.cardColors(containerColor = if (isUser) Color(0xFF244437) else Panel),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Column(Modifier.padding(13.dp)) {
                                    Text(
                                        if (isUser) "YOU" else "QWEN4",
                                        color = if (isUser) Accent else Muted,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(message.content, color = Color.White)
                                }
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.weight(1f),
                        enabled = modelLoaded && !busy,
                        placeholder = { Text("Message Qwen4…") },
                        maxLines = 4
                    )
                    Button(
                        onClick = {
                            val text = prompt.trim()
                            if (text.isNotEmpty() && modelLoaded) {
                                prompt = ""
                                messages.add(ChatMessage("user", text))
                                messages.add(ChatMessage("assistant", ""))
                                scope.launch {
                                    busy = true
                                    try {
                                        engine?.sendUserPrompt(text)?.collect { token ->
                                            val last = messages.lastIndex
                                            if (last >= 0 && messages[last].role == "assistant") {
                                                messages[last] = messages[last].copy(content = messages[last].content + token)
                                            }
                                        } ?: error("Inference engine is unavailable")
                                    } catch (error: Throwable) {
                                        val last = messages.lastIndex
                                        if (last >= 0 && messages[last].role == "assistant" && messages[last].content.isEmpty()) {
                                            messages[last] = messages[last].copy(content = "Generation failed: ${error.message ?: error.javaClass.simpleName}")
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = modelLoaded && !busy && prompt.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.dp)
                        else Text("Send")
                    }
                }
            }
        }
    }
}
