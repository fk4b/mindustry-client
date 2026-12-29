package mindustry.client.fallen;

import mindustry.game.Team;
import org.junit.jupiter.api.*;

import static mindustry.client.fallen.DamageHeatmap.*;
import static org.junit.jupiter.api.Assertions.*;

class DamageHeatmapTests{
    private final History h = new History();

    @Test
    void damageAccumulatesAcrossRepairsAndDeathsExpireSeparately(){
        h.advance(Team.sharded, true, 10, 0);
        h.record(1, 8, 8, 4, 90, false);
        h.record(1, 8, 8, 4, 50, false);
        h.record(1, 8, 8, 4, 0, true);
        h.advance(Team.sharded, true, 11, 1000);
        h.record(1, 12, 12, 8, 10, false);
        h.record(2, 24, 8, 4, 40, false);
        h.advance(Team.sharded, true, 12, 5000);
        assertEquals(150f, h.maximum);
        assertEquals(150f, h.cells.get(1).damage);
        assertEquals(1, h.cells.get(1).destroyed);
        assertEquals(8f, h.cells.get(1).radius);
        h.advance(Team.sharded, true, 13, 6000);
        assertEquals(10f, h.cells.get(1).damage);
        assertEquals(0, h.cells.get(1).destroyed);
        assertEquals(40f, h.maximum);
        h.advance(Team.sharded, true, 16, 9000);
        assertTrue(h.cells.isEmpty());
        assertEquals(0f, h.maximum);
    }

    @Test
    void whenWavesAreDisabledUseThreeMinutesOfGameTime(){
        h.advance(Team.sharded, false, 1, 0);
        h.record(0, 0, 0, 4, 30, false);
        h.advance(Team.sharded, false, 1, 60 * 60);
        h.record(1, 8, 0, 4, 0, true);
        h.advance(Team.sharded, false, 1000, 180 * 60 - 1);
        assertEquals(2, h.cells.size);
        h.advance(Team.sharded, false, 1000, 180 * 60);
        assertNull(h.cells.get(0));
        assertEquals(1, h.cells.get(1).destroyed);
        assertEquals(0f, h.maximum);
        h.advance(Team.sharded, false, 1000, 240 * 60);
        assertTrue(h.cells.isEmpty());
    }

    @Test
    void teamModeOrTimeChangesClearHistory(){
        h.advance(Team.sharded, true, 3, 10);
        h.record(10, 0, 0, 4, 25f, false);
        h.advance(Team.crux, true, 3, 10);
        assertTrue(h.cells.isEmpty());
        h.record(10, 0, 0, 4, 12f, false);
        h.advance(Team.crux, false, 3, 10);
        assertTrue(h.cells.isEmpty());
        h.record(10, 0, 0, 4, 9f, false);
        h.advance(Team.crux, false, 3, 5);
        assertTrue(h.cells.isEmpty());
        assertEquals(0f, h.maximum);
    }

    @Test
    void limitsNewLocationsWhileRetainingExistingOnes(){
        h.advance(Team.sharded, true, 1, 0);
        for(float invalid : new float[]{0f, -10f, Float.NaN, Float.POSITIVE_INFINITY}){
            h.record(1, 0, 0, 4, invalid, false);
        }
        assertTrue(h.cells.isEmpty());
        for(int i = 0; i < maxCells + 20; i++) h.record(i, 0, 0, 4, 1, false);
        assertEquals(maxCells, h.cells.size);
        h.record(1, 0, 0, 4, 15, false);
        assertEquals(16f, h.maximum);
        h.advance(Team.sharded, true, 2, 1);
        h.record(1, 0, 0, 4, 2, false);
        h.advance(Team.sharded, true, 4, 2);
        assertEquals(1, h.cells.size);
        assertEquals(2f, h.maximum);
    }
}
