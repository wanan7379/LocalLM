package io.locallm.app.engine

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ChatTurn(
    val role: String,
    val text: String,
    val images: List<String> = emptyList(),
    val audioWav: ByteArray? = null,
)

/** OpenAI 兼容的本地客户端（/v1/chat/completions，流式 + 视觉输入） */
object ChatClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()

    private val json = "application/json".toMediaType()

    @Volatile
    private var current: Call? = null

    fun cancel() {
        current?.cancel()
        current = null
    }

    fun chat(
        baseUrl: String,
        turns: List<ChatTurn>,
        model: String = "local",
        temperature: Double = 0.7,
        maxTokens: Int = 768,
        onReasoning: (String) -> Unit,
        onText: (String) -> Unit,
    ): String {
        val arr = JSONArray()
        turns.forEach { t ->
            val o = JSONObject().put("role", t.role)
            if (t.images.isEmpty() && t.audioWav == null) {
                o.put("content", t.text)
            } else {
                val parts = JSONArray()
                if (t.text.isNotBlank()) {
                    parts.put(JSONObject().put("type", "text").put("text", t.text))
                }
                t.images.forEach { b64 ->
                    parts.put(
                        JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")),
                    )
                }
                t.audioWav?.let { wav ->
                    parts.put(
                        JSONObject().put("type", "input_audio")
                            .put(
                                "input_audio",
                                JSONObject()
                                    .put("data", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP))
                                    .put("format", "wav"),
                            ),
                    )
                }
                o.put("content", parts)
            }
            arr.put(o)
        }

        val body = JSONObject()
            .put("model", model)
            .put("messages", arr)
            .put("stream", true)
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .toString()

        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .withAuth()
            .post(body.toRequestBody(json))
            .build()

        val call = http.newCall(req)
        current = call
        val text = StringBuilder()
        val reasoning = StringBuilder()
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${resp.body?.string()?.take(200) ?: ""}")
                }
                val source = resp.body!!.source()
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    val delta = deltaOf(payload) ?: continue
                    delta.second?.let { if (it.isNotEmpty()) { text.append(it); onText(it) } }
                    delta.first?.let { if (it.isNotEmpty()) { reasoning.append(it); onReasoning(it) } }
                }
            }
        } finally {
            current = null
        }
        return if (text.isNotEmpty()) text.toString() else reasoning.toString()
    }

    /** 语音转写：POST /v1/audio/transcriptions（OpenAI 兼容 multipart） */
    fun transcribe(baseUrl: String, wav: ByteArray): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "local")
            .addFormDataPart("response_format", "json")
            .build()
        val req = Request.Builder().url("$baseUrl/audio/transcriptions").withAuth().post(body).build()
        val call = http.newCall(req)
        current = call
        try {
            call.execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(200)}")
                // 有的实现会把 whisper 日志混进 text 里，统一清一遍
                return WhisperManager.cleanTranscript(JSONObject(raw).optString("text", ""))
            }
        } finally {
            current = null
        }
    }

    private fun Request.Builder.withAuth(): Request.Builder {
        val key = ServerManager.apiKey().trim()
        return if (key.isBlank()) this else header("Authorization", "Bearer $key")
    }

    /** @return (reasoning 增量, content 增量) */
    private fun deltaOf(payload: String): Pair<String?, String?>? {
        val delta = try {
            JSONObject(payload).optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("delta")
        } catch (_: Exception) {
            null
        } ?: return null
        return read(delta, "reasoning_content") to read(delta, "content")
    }

    private fun read(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optString(key, "")
        return if (v == "null") null else v
    }
}
