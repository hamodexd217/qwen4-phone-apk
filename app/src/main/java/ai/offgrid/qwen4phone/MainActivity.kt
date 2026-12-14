package ai.offgrid.qwen4phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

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

private val http = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(180, TimeUnit.SECONDS)
    .callTimeout(190, TimeUnit.SECONDS)
    .build()

@Composable
private fun QwenPhoneApp() {
    var endpoint by remember { mutableStateOf("http://127.0.0.1:8080") }
    var connection by remember { mutableStateOf("Not connected") }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val scope = rememberCoroutineScope()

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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("QWEN4 PHONE", color = Accent, fontWeight = FontWeight.Bold)
                        Text("Your on-device AI companion", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Surface(color = if (connected) Color(0xFF183B30) else Color(0xFF3A2B25), shape = CircleShape) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Spacer(Modifier.size(7.dp).background(if (connected) Accent else Color(0xFFFFB38A), CircleShape))
                            Spacer(Modifier.size(6.dp))
                            Text(if (connected) "ONLINE" else "OFFLINE", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("ENGINE CONNECTION", color = Accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(
                            value = endpoint,
                            onValueChange = { endpoint = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Server URL") },
                            placeholder = { Text("http://192.168.1.10:8080") }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        connection = try {
                                            val base = endpoint.trim().trimEnd('/')
                                            val request = Request.Builder().url("$base/health").get().build()
                                            val result = withContext(Dispatchers.IO) {
                                                http.newCall(request).execute().use { response ->
                                                    if (!response.isSuccessful) error("HTTP ${response.code}")
                                                    response.body?.string().orEmpty()
                                                }
                                            }
                                            connected = true
                                            "Connected · $result"
                                        } catch (e: Exception) {
                                            connected = false
                                            "Connection failed · ${e.message ?: "unknown error"}"
                                        }
                                        busy = false
                                    }
                                },
                                enabled = !busy && endpoint.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                            ) { Text("Connect") }
                            Spacer(Modifier.size(10.dp))
                            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
                            Text(connection, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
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
                                    Text("Ready when your engine is.", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text("Connect to a running Qwen4 Phone server, then send your first message.", color = Muted)
                                }
                            }
                        }
                    }
                    items(messages) { message ->
                        val isUser = message.role == "user"
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                            Card(
                                modifier = Modifier.fillMaxWidth(0.88f),
                                colors = CardDefaults.cardColors(containerColor = if (isUser) Color(0xFF244437) else Panel),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Column(Modifier.padding(13.dp)) {
                                    Text(if (isUser) "YOU" else "QWEN4", color = if (isUser) Accent else Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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
                        enabled = !busy,
                        placeholder = { Text("Message Qwen4…") },
                        maxLines = 4
                    )
                    Button(
                        onClick = {
                            val text = prompt.trim()
                            if (text.isNotEmpty()) {
                                prompt = ""
                                messages.add(ChatMessage("user", text))
                                scope.launch {
                                    busy = true
                                    try {
                                        val base = endpoint.trim().trimEnd('/')
                                        val history = JSONArray()
                                        messages.forEach { history.put(JSONObject().put("role", it.role).put("content", it.content)) }
                                        val payload = JSONObject()
                                            .put("model", "qwen4-phone")
                                            .put("messages", history)
                                            .put("stream", false)
                                        val request = Request.Builder()
                                            .url("$base/v1/chat/completions")
                                            .post(payload.toString().toRequestBody("application/json".toMediaType()))
                                            .build()
                                        val answer = withContext(Dispatchers.IO) {
                                            http.newCall(request).execute().use { response ->
                                                val body = response.body?.string().orEmpty()
                                                if (!response.isSuccessful) error("HTTP ${response.code}: $body")
                                                JSONObject(body).getJSONArray("choices")
                                                    .getJSONObject(0).getJSONObject("message").getString("content")
                                            }
                                        }
                                        messages.add(ChatMessage("assistant", answer))
                                        connected = true
                                    } catch (e: Exception) {
                                        messages.add(ChatMessage("assistant", "Request failed: ${e.message ?: "unknown error"}"))
                                    }
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && prompt.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.dp)
                        else Text("Send")
                    }
                }
                Text(
                    "Phase 1 · Companion client. The model engine and model pack are not bundled in this APK yet.",
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}
