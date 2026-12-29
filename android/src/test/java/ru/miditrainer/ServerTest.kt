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
        val exercise = JSONObject(java.io.File("../protocol/steps.json").readText())
        val next = uid()
        teacher("lesson-control",JSONObject().put("task","custom").put("bpm",65).put("tab",tab)
            .put("id",next).put("exercise",exercise))
        val custom = pendingOrder(report(order.setup,id),tab,id,0)!!
        assertEquals(Exercise.parse(exercise),custom.setup.score)
        assertEquals("applied",report(custom.setup,next).getJSONObject("command").getString("state"))
        Thread.sleep(1100)
        val summary = evaluate(custom.setup,emptyList()).payload(custom.setup,"screen",assignment=next)
        assertEquals(201,api.post("lessons",key,summary).first)
        val results = JSONArray(teacher("lessons"))
        val item = (0 until results.length()).map { results.getJSONObject(it) }.single { it.optString("assignmentId")==next }
        assertEquals("[0,1,2,4,5,6]",item.getJSONArray("targets").toString())

        val window = uid()
        fun sync(w: String, running: Boolean, done: String) = JSONObject(api.post("lesson-control",key,
            heartbeat(tab,next,custom.setup,running,false,w,done,true)).second)
        sync(window,false,"")
        val runId = uid()
        val request = JSONObject().put("task","custom").put("bpm",65).put("tab",tab)
            .put("id",runId).put("exercise",exercise).put("action","start").put("window",window)
        teacher("lesson-control",request)
        val start = pendingOrder(sync(window,false,""),tab,next,0)!!
        assertTrue(start.allowed(window,false))
        assertFalse(start.allowed(window,true))
        assertFalse(start.allowed(uid(),false))
        assertFalse(start.allowed("",false))
        val live = uid()
        assertEquals("applied",sync(live,true,runId).getJSONObject("command").getString("state"))
        assertNull(pendingOrder(sync(live,true,runId),tab,runId,0))
        val stopId = uid()
        teacher("lesson-control",request.put("action","stop").put("window",live).put("id",stopId))
        val stop = pendingOrder(sync(live,true,runId),tab,runId,0)!!
        assertTrue(stop.allowed(live,true))
        assertFalse(stop.allowed(live,false))
        assertEquals("applied",sync(uid(),false,stopId).getJSONObject("command").getString("state"))

        val demoWindow = uid()
        sync(demoWindow,false,stopId)
        val demoId = uid()
        teacher("lesson-control",request.put("action","demo").put("window",demoWindow)
            .put("id",demoId).put("repeats",3))
        val response = sync(demoWindow,false,stopId)
        val demo = pendingOrder(response,tab,next,0)!!
        assertEquals(3,demo.repeats)
        assertTrue(demo.allowed(demoWindow,false))
        for (bad in listOf(0,9,2.5,"3")) {
            response.getJSONObject("command").put("repeats",bad)
            assertNull(pendingOrder(response,tab,next,0))
        }
        val confirm = heartbeat(tab,demoId,custom.setup,true,false,uid(),demoId,true,true,demoPlays=3)
        val applied = JSONObject(api.post("lesson-control",key,confirm).second)
        assertEquals("applied",applied.getJSONObject("command").getString("state"))
        assertNull(pendingOrder(applied,tab,demoId,0))
        assertEquals(2,JSONArray(teacher("lessons")).length())
    }
}
