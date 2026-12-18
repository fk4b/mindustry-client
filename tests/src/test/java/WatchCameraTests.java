package mindustry.client.morj;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

class WatchCameraTests{
    @Test
    void limitsEachViewAndRespondsToRateChange(){
        var clock = new WatchWindows.CaptureClock();
        assertTrue(clock.due(0, 15));
        assertFalse(clock.due(16_666_667, 15));
        assertTrue(clock.due(66_666_667, 15));
        assertFalse(clock.due(67_000_000, 15));
        assertTrue(clock.due(67_000_000, 0));
        assertTrue(clock.due(68_000_000, 0));
        assertTrue(clock.due(69_000_000, 10));
        assertFalse(clock.due(168_000_000, 10));
        assertTrue(clock.due(169_000_000, 10));
    }

    @Test
    void doesNotCatchUpAfterWindowWasHidden(){
        var clock = new WatchWindows.CaptureClock();
        assertTrue(clock.due(0, 30));
        assertTrue(clock.due(9_000_000_000L, 30));
        assertFalse(clock.due(9_010_000_000L, 30));
    }
}
