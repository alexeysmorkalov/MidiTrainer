package ru.miditrainer

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class Transport(private val host: String = HOST) {
    fun post(endpoint: String, token: String, json: String): Pair<Int, String> {
        val connection = URL("$host/api/$endpoint").openConnection() as HttpURLConnection
        return try {
            connection.apply {
                connectTimeout = 4000
                readTimeout = 5000
                instanceFollowRedirects = false
                useCaches = false
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            connection.outputStream.use { it.write(json.toByteArray()) }
            val code = connection.responseCode
            code to if (code == 200) connection.inputStream.bufferedReader().use { it.readText() } else ""
        } finally { connection.disconnect() }
    }
}

fun heartbeat(tab: String, ack: String, setup: Setup, running: Boolean, midi: Boolean,
              window: String = "", done: String = "", sharing: Boolean = false, demo: Boolean = false,
              voice: String = "", joined: Boolean = false, demoPlays: Int = 1, mode: String = "", guide: Guide = Guide.BOTH,
              range: IntRange? = null, loop: Boolean = false) =
    JSONObject().put("protocol",1).put("exercise",setup.exercise?.json()).put("tab", tab).put("ack", ack).put("task", setup.task).put("bpm", setup.bpm)
        .apply {
            put("pieces",true).put("duetScoring",true)
            if (demo && range != null) put("from_bar",range.first).put("to_bar",range.last)
            if (demo && loop) put("loop",true)
            put("maxDemoPlays", MAX_PLAYS).put("lessonModes",true).put("practice",true).put("duet",true)
            if (demo && setup.score.duet) put("guide",if (mode=="practice") "none" else guide.name.lowercase())
            if (demo && mode.isNotEmpty()) put("mode",mode)
            if (demo) put("demoPlays",demoPlays)
            if (voice.isNotEmpty()) put("voice",voice).put("joined",joined)
            if (window.isNotEmpty()) put("window",window).put("sharing",sharing).put("demo",demo)
            if (done.isNotEmpty()) put("done",done)
        }
        .put("running", running).put("source", if (midi) "midi" else "screen").toString()

data class VoiceLink(val request: String = "", val pin: String = "", val connected: Boolean = false) {
    fun update(sent: String, reply: JSONObject): VoiceLink {
        if (request.isEmpty() || sent != request) return this
        val link = reply.optJSONObject("voice") ?: return VoiceLink()
        return when (link.optString("state")) {
            "connected" -> VoiceLink(request, connected = true)
            "waiting" -> {
                val digits = link.optString("pin")
                if (!connected && digits.matches(Regex("[0-9]{4}"))) VoiceLink(request, digits)
                else VoiceLink()
            }
            else -> VoiceLink()
        }
    }
}
