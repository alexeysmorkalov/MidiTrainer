package ru.miditrainer

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DuetReportTest {
    private val setup = Setup("custom",60,Exercise.parse(JSONObject(java.io.File("../protocol/duet.json").readText())))
    private val attacks = listOf(Attack(0.0,36,1,55),Attack(-10.0,60,1,90),Attack(100.0,60,1,60),
        Attack(1200.0,63,1,70),Attack(3100.0,54,1,50),Attack(4012.0,67,1,80),Attack(4000.0,72,1,77))

    @Test fun noFalseResults() {
        assertNull(duetReport(setup,attacks,false,false))
        assertNull(duetReport(setup,attacks,true,true))
        assertNull(duetReport(setup,emptyList(),true,false))
        assertNull(duetReport(setup,listOf(Attack(0.0,60)),true,false))
        val r = duetReport(setup,attacks,true,false)!!
        assertFalse(r.right.summary().contains("цель"))
        assertEquals(60,r.right.extras.single().note)
        assertEquals(54,r.unassigned.single().note)
        val extra = JSONObject(r.payload("")).getJSONObject("duet").getJSONArray("unassigned").getJSONObject(0)
        assertFalse(extra.has("note"))
        assertFalse(extra.has("velocity"))
        assertEquals(1,r.left.notes.count { it.attack == null })
        assertEquals(4,r.right.notes.count { it.attack != null })
        assertTrue(r.detail(r.left.notes.last()).contains("Такт 2 · доля 1"))
    }

    @Test fun independentRhythmsAndChordDetails() {
        val mixed = Setup("custom",60,Exercise("mixed",1,"Ритм","both",
            List(8){Step(listOf(60,64))},"eighth",List(12){Step(listOf(36))},"triplet"))
        val data = listOf(Attack(501.0,60,1,80),Attack(530.0,64,1,90),Attack(320.0,36,1,56))
        val r = duetReport(mixed,data,true,false,VelocityGoals(left=60))!!
        assertEquals(6,r.setup.score.division)
        assertEquals(listOf(1,30),r.right.notes.mapNotNull { it.offsetMs })
        assertEquals(listOf(-13),r.left.notes.mapNotNull { it.offsetMs })
        assertTrue(r.detail(r.left.notes[1],r.left.goal).contains("Δ -4"))
        assertTrue(r.right.extras.isEmpty() && r.unassigned.isEmpty())
    }

    @Test fun voiceRoundTrip() {
        assumeTrue(System.getenv("MIDI_LOCAL_TEST") == "1")
        val host = "http://127.0.0.1:18080"
        val api = Transport(host)
        val token = uid()+uid()
        val tab = uid()
        val voice = uid()
        val window = uid()
        fun sync(midi: Boolean, joined: Boolean, ack: String = ""): JSONObject {
            val running = ack.isNotEmpty()
            val body = heartbeat(tab,ack,setup,running,midi,if (running) uid() else window,ack,true,
                voice=voice,joined=joined)
            return JSONObject(api.post("lesson-control",token,body).second)
        }
        fun call(name: String, args: JSONObject, error: Boolean = false): JSONObject {
            val conn = URL("$host/mcp").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 3000
                conn.readTimeout = 10000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type","application/json")
                conn.setRequestProperty("Accept","application/json, text/event-stream")
                val request = JSONObject().put("jsonrpc","2.0").put("id",1).put("method","tools/call")
                    .put("params",JSONObject().put("name",name).put("arguments",args))
                conn.outputStream.use { it.write(request.toString().toByteArray()) }
                val reply = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("result")
                assertEquals(error,reply.optBoolean("isError"))
                return if (error) reply else reply.getJSONObject("structuredContent")
            } finally { conn.disconnect() }
        }
        val pin = sync(false,false).getJSONObject("voice").getString("pin")
        val session = call("join_lesson",JSONObject().put("code",pin)).getString("session_id")
        fun args() = JSONObject().put("session_id",session)
        sync(false,true)
        call("start_exercise",args().put("request_id","no-midi"),true)
        sync(true,true)
        assertTrue(call("get_lesson_status",args()).getBoolean("duet_ready"))
        val run = call("start_exercise",args().put("request_id","duet")
            .put("velocity_goals",JSONObject().put("left",50).put("right",85)))
        val id = run.getString("attempt_id")
        val order = pendingOrder(sync(true,true),tab,"",0)!!
        assertEquals(id,order.id)
        assertEquals(VelocityGoals(50,85),order.goals)
        assertEquals("applied",sync(true,true,id).getJSONObject("command").getString("state"))
        val report = duetReport(order.setup,attacks,true,false,order.goals,id)!!
        assertTrue(report.left.summary().contains("цель 50"))
        assertTrue(report.detail(report.left.notes.first(),report.left.goal).contains("Δ +5"))
        val body = report.payload(id)
        Thread.sleep(1100)
        assertEquals(201,api.post("lessons",token,body).first)
        assertEquals(204,api.post("lessons",token,body).first)
        val received = call("get_result",args().put("attempt_id",id)).getJSONObject("result")
        assertEquals(report.id,received.getString("id"))
        assertTrue(JSONObject(body).getJSONObject("duet").similar(received.getJSONObject("duet")))
    }
}
