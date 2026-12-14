package org.agty.aiassistant.speech;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PcmLevelTest {
    @Test void measuresSilenceAndSignedPcmWithoutDependingOnPolarity() {
        assertEquals(-96, PcmLevel.decibels(new byte[640], 640));
        assertEquals(-6.0206, PcmLevel.decibels(new byte[]{0, 64, 0, (byte) 192}, 4), 0.0001);
        assertEquals(0, PcmLevel.decibels(new byte[]{0, (byte) 128}, 2));
    }
    @Test void ignoresUnusedBufferTailAndRejectsIncompleteSamples() {
        assertEquals(-96, PcmLevel.decibels(new byte[]{0, 0, -1, 127}, 2));
        assertThrows(IllegalArgumentException.class, () -> PcmLevel.decibels(new byte[3], 3));
    }
}
