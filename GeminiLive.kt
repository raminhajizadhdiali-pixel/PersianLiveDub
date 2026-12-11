package app.persianlivedub

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiLive(
    private val apiKey: String,
    private val model: String,
    private val voice: String,
    private val onAudio: (ByteArray) -> Unit,
    private val onText: (String) -> Unit,
    private val onTurn: () -> Unit,
    private val onReady: () -> Unit,
    private val onDisconnect: (String) -> Unit,
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var closedByUs = false
    @Volatile private var gen = 0

    private val instruction =
        "You are a live simultaneous interpreter. Everything you hear is audio from videos or media " +
        "playing on a phone. Translate all speech you hear into natural, fluent spoken Persian (Farsi), " +
        "keeping the speaker's tone. Speak only the translation: no introductions, comments or " +
        "explanations. Do not describe music or sound effects. If the speech is already Persian, stay " +
        "silent. Keep the delay short and translate sentence by sentence."

    fun connect() {
        closedByUs = false
        ready = false
        val my = ++gen
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (my != gen) return
                webSocket.send(setupMessage())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (my == gen) handle(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (my == gen) handle(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                disconnected(my, "کد $code $reason")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                disconnected(my, "خطا ${response?.code ?: ""} ${t.message ?: ""}")
            }
        })
    }

    private fun disconnected(my: Int, reason: String) {
        ready = false
        if (closedByUs || my != gen) return
        onDisconnect(reason.trim())
    }

    private fun setupMessage(): String {
        val voiceCfg = JSONObject().put(
            "voiceConfig",
            JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
        )
        val genCfg = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", voiceCfg)
        val setup = JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", genCfg)
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction)))
            )
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    private fun handle(raw: String) {
        val o = try { JSONObject(raw) } catch (e: Exception) { return }
        if (o.has("setupComplete")) {
            ready = true
            onReady()
        }
        val sc = o.optJSONObject("serverContent") ?: return
        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val data = inline.optString("data")
                if (data.isNotEmpty()) onAudio(Base64.decode(data, Base64.DEFAULT))
            }
        }
        val t = sc.optJSONObject("outputTranscription")?.optString("text")
        if (!t.isNullOrEmpty()) onText(t)
        if (sc.optBoolean("turnComplete")) onTurn()
    }

    fun sendAudio(pcm16k: ByteArray) {
        if (!ready) return
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("data", Base64.encodeToString(pcm16k, Base64.NO_WRAP))
                    .put("mimeType", "audio/pcm;rate=16000")
            )
        )
        ws?.send(msg.toString())
    }

    fun close() {
        closedByUs = true
        ready = false
        try { ws?.close(1000, "bye") } catch (e: Exception) { }
    }
}
