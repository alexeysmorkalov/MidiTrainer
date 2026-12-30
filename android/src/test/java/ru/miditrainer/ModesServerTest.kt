package ru.miditrainer

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModesServerTest {
    @Test fun mcpToAndroidAndBack() {
        assumeTrue(System.getenv("MIDI_LOCAL_TEST")=="1")
        val host = "http://127.0.0.1:18080"
        val api = Transport(host)
        val key = uid()+uid()
        val tab = uid()
        val link = uid()
        var window = uid()
        var config = Setup()
        var mode = ""
        var ack = ""
        var done = ""
        var count = 1
        var active = false
        var guide = Guide.BOTH
        var range: IntRange? = null
        var loop = false
        var token = ""
        fun report(): JSONObject {
            val msg = heartbeat(tab,ack,config,active,false,window,done,true,active,link,token.isNotEmpty(),count,mode,guide,range,loop)
            val (code,body) = api.post("lesson-control",key,msg)
            assertEquals(200,code)
            return JSONObject(body)
        }
        fun rpc(name: String,args: JSONObject): JSONObject {
            val conn = URL("$host/mcp").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type","application/json")
            conn.setRequestProperty("Accept","application/json, text/event-stream")
            val body = JSONObject().put("jsonrpc","2.0").put("id",1).put("method","tools/call")
                .put("params",JSONObject().put("name",name).put("arguments",args))
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                .getJSONObject("result").getJSONObject("structuredContent")
        }
        token = rpc("join_lesson",JSONObject().put("code",report().getJSONObject("voice").getString("pin")))
            .getString("session_id")
        assertEquals("connected",report().getJSONObject("voice").getString("state"))
        fun execute(name: String,args: JSONObject,expected: String) {
            val task = FutureTask { rpc(name,args.put("session_id",token).put("request_id",uid())) }
            thread(isDaemon=true) { task.run() }
            val order = (1..100).firstNotNullOfOrNull {
                Thread.sleep(20)
                pendingOrder(report(),tab,ack,0)
            } ?: error("No command for $name")
            assertEquals(expected,order.action)
            assertEquals(args.optInt("bars"),order.bars)
            if (expected.isNotEmpty()) assertTrue(order.allowed(window,active))
            active = expected == "demo" || expected == "tempo"
            guide = order.guide
            range = order.range
            loop = order.loop
            if (expected.isEmpty()) ack = order.id
            config = order.setup
            mode = order.mode
            if (order.action!="tempo") window=uid()
            if (order.action=="demo") { ack=order.id; count=order.repeats }
            done = order.id
            assertEquals("applied",report().getJSONObject("command").getString("state"))
            assertEquals("applied",task.get().getString("state"))
        }
        val bass = rhythmChecks.single { it.rhythm=="shuffle" }
        execute("play_example",JSONObject().put("exercise",bass.json()).put("mode","echo"),"demo")
        assertEquals(3,count)
        assertEquals(bass,config.score)
        execute("stop_exercise",JSONObject(),"stop")
        execute("play_example",JSONObject().put("mode","bass"),"demo")
        execute("set_exercise",JSONObject().put("bpm",55),"tempo")
        assertEquals("bass",mode)
        assertEquals(55,config.bpm)
        execute("stop_exercise",JSONObject(),"stop")
        assertEquals("",mode)
        val cues = Exercise("solo",1,"Практика","left",listOf(48,53,55).map { Step(listOf(it),4) })
        execute("play_example",JSONObject().put("mode","practice").put("exercise",cues.json())
            .put("bpm",60).put("repeats",4),"demo")
        assertEquals("practice",mode)
        assertEquals(4,count)
        assertEquals(cues,config.score)
        execute("stop_exercise",JSONObject(),"stop")
        execute("play_example",JSONObject().put("mode","practice").put("bars",2),"demo")
        assertEquals(1,count)
        execute("stop_exercise",JSONObject(),"stop")
        val duet = Exercise.parse(JSONObject(java.io.File("../protocol/duet.json").readText()))
        execute("set_exercise",JSONObject().put("exercise",duet.json()),"")
        assertFalse(active)
        assertEquals(duet,config.score)
        for (choice in Guide.entries) {
            execute("play_example",JSONObject().put("guide",choice.name.lowercase()).put("repeats",4),"demo")
            assertEquals(choice,guide)
            assertEquals(4,count)
            execute("stop_exercise",JSONObject(),"stop")
        }
        execute("play_example",JSONObject().put("mode","practice"),"demo")
        assertEquals(Guide.NONE,guide)
        execute("stop_exercise",JSONObject(),"stop")
        execute("set_exercise",JSONObject().put("exercise",cues.json()),"")
        assertFalse(config.score.duet)
        val piece = Exercise.parse(JSONObject(java.io.File("../protocol/blues.json").readText()))
        execute("set_exercise",JSONObject().put("exercise",piece.json()),"")
        assertFalse(active)
        assertEquals(12,config.score.bars)
        execute("play_example",JSONObject().put("from_bar",5).put("to_bar",8).put("repeats",3),"demo")
        assertEquals(5..8,range)
        assertEquals(3,count)
        execute("stop_exercise",JSONObject(),"stop")
        execute("play_example",JSONObject(),"demo")
        assertNull(range)
        assertEquals(piece,config.score)
        execute("stop_exercise",JSONObject(),"stop")
        val dense = duet.copy(steps=List(768){ Step(listOf(60,64,67,72)) },rhythm="triplet",
            leftSteps=List(768){ Step(listOf(36,40,43,48)) },leftRhythm="triplet")
        execute("set_exercise",JSONObject().put("exercise",dense.json()),"")
        execute("play_example",JSONObject().put("from_bar",64).put("to_bar",64).put("mode","practice").put("loop",true),"demo")
        assertTrue(loop)
        assertEquals(64..64,range)
        assertEquals(dense,config.score)
        execute("stop_exercise",JSONObject(),"stop")
    }
}
