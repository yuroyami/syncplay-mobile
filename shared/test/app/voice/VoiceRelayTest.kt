package app.voice

import app.protocol.WireMessage
import app.voice.protocol.ControlLine
import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceRelayTest {

    @Test
    fun aRelayServerGetsAVoiceMessage() {
        val line = ControlLine.PREFIX + "AQEAAQAB"
        assertEquals(WireMessage.voice("AQEAAQAB"), voiceMessage(line, relay = true))
    }

    @Test
    fun anyOtherServerGetsAChatLine() {
        val line = ControlLine.PREFIX + "AQEAAQAB"
        assertEquals(WireMessage.chatRequest(line), voiceMessage(line, relay = false))
    }

    @Test
    fun aRelayedTokenBecomesAControlLineAgain() {
        assertEquals(ControlLine.PREFIX + "AQEAAQAB", controlLineOf(WireMessage.voice("AQEAAQAB", username = "bob")))
    }
}
