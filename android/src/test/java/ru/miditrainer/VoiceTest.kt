package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceTest {
    @Test fun leadingZerosAndLateUpdates() {
        val link = VoiceLink(uid())
        val waiting = JSONObject("""{"voice":{"state":"waiting","pin":"0042"}}""")
        val connected = JSONObject("""{"voice":{"state":"connected"}}""")
        assertEquals("0042",link.update(link.request,waiting).pin)
        assertEquals(link,link.update(uid(),connected))
        assertEquals(VoiceLink(),VoiceLink().update(link.request,connected))
        val session = link.update(link.request,connected)
        assertTrue(session.connected)
        assertEquals("",session.pin)
        assertEquals(VoiceLink(),session.update(link.request,waiting))
        assertEquals(VoiceLink(),session.update(link.request,JSONObject()))
        for (bad in listOf("123","12345","00a1","１２３４")) {
            waiting.getJSONObject("voice").put("pin",bad)
            assertEquals(VoiceLink(),link.update(link.request,waiting))
        }
    }
    @Test fun explicitOptIn() {
        val tab = uid()
        val id = uid()
        assertFalse(JSONObject(heartbeat(tab,"",Setup(),false,false)).has("voice"))
        val msg = JSONObject(heartbeat(tab,"",Setup(),false,false,voice=id,joined=true))
        assertEquals(id,msg.getString("voice"))
        assertTrue(msg.getBoolean("joined"))
    }
}
