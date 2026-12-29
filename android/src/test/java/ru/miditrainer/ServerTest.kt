package ru.miditrainer

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ServerTest {
    @Test fun roundTrip() {
        assumeTrue(System.getenv("MIDI_LOCAL_TEST") == "1")
        val host = "http://127.0.0.1:18080"
        val api = Transport(host)
        val secret = uid()+uid()
        val key = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }
        val tab = uid()
        val id = uid()
        fun teacher(path: String, request: JSONObject? = null): String {
            val conn = URL("$host/api/$path").openConnection() as HttpURLConnection
            conn.setRequestProperty("Authorization","Bearer $secret")
            if (request != null) {
                conn.requestMethod = "PUT"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type","application/json")
                conn.outputStream.use { it.write(request.toString().toByteArray()) }
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        }
        fun report(config: Setup, ack: String) = JSONObject(api.post("lesson-control",key,
            heartbeat(tab,ack,config,false,false)).second)
        report(Setup(),"")
        teacher("lesson-control",JSONObject().put("task","transition").put("bpm",75).put("tab",tab).put("id",id))
        val order = pendingOrder(report(Setup(),""),tab,"",0)!!
        assertEquals(Setup("transition",75),order.setup)
        report(order.setup,order.id)
        assertEquals("applied",JSONObject(teacher("lesson-control")).getJSONObject("command").getString("state"))
        val body = evaluate(order.setup,listOf(Attack(12.0,60))).payload(order.setup,"screen")
        assertEquals(201,api.post("lessons",key,body).first)
        // Lost response: resend the exact persisted payload.
        assertEquals(204,api.post("lessons",key,body).first)
        val list = JSONArray(teacher("lessons"))
        assertEquals(1,list.length())
        assertEquals(12,list.getJSONObject(0).getJSONArray("offsetsMs").getInt(0))
    }
}
