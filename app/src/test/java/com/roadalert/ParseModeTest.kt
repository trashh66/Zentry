package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Test

class ParseModeTest {
    @Test fun spotifyRepeatStates() {
        assertEquals(0, parseMode("TURN_REPEAT_ALL_ON", "Start repeating all tracks", "repeat", false).first)
        assertEquals(1, parseMode("TURN_REPEAT_ONE_ON", "Start repeating one track", "repeat", true).first)
        assertEquals(2, parseMode("TURN_REPEAT_ONE_OFF", "Stop repeating", "repeat", true).first)
    }

    @Test fun spotifyShuffle() {
        assertEquals(1, parseMode("TURN_SHUFFLE_OFF", "Toggle shuffle", "shuffle", false).first)
        assertEquals(0, parseMode("TURN_SHUFFLE_ON", "Toggle shuffle", "shuffle", false).first)
    }

    @Test fun otherPlayersByName() {
        assertEquals(0, parseMode("repeat", "Repeat", "repeat", false).first)
        assertEquals(1, parseMode("repeat_off", "Turn repeat off", "repeat", false).first)
    }
}
