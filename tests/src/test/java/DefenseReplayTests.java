package mindustry.client.fallen;

import arc.math.geom.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static mindustry.client.fallen.DefenseReplay.*;
import static org.junit.jupiter.api.Assertions.*;

class DefenseReplayTests{
    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void setup(){
        player = mindustry.gen.Player.create();
        player.team(Team.sharded);
        logic.reset();
        world.loadGenerator(32, 32, tiles -> {
            for(int x = 0; x < tiles.width; x++){
                for(int y = 0; y < tiles.height; y++){
                    tiles.set(x, y, new Tile(x, y, Blocks.sand, Blocks.air, Blocks.air));
                }
            }
        });
        state.set(State.playing);
        state.rules.unitCap = 10;
    }

    @Test
    void boundedHistoryPreservesPlaybackWhileNewFramesArrive(){
        var h = new History();
        for(int i = 0; i <= 2 * maxFrames; i++) h.append(new Frame(i * interval));
        var clip = h.snapshot();
        assertEquals(maxFrames, clip.length);
        assertEquals(duration, clip[clip.length - 1].tick - clip[0].tick);
        h.append(new Frame(10000));
        assertEquals(1, h.frames.size());
        assertEquals(2 * maxFrames * interval, clip[clip.length - 1].tick);
        h.clear();
        assertTrue(h.frames.isEmpty());
        assertEquals(maxFrames, clip.length);
    }

    @Test
    void coalescesHitsWithoutLosingDestruction(){
        var h = new History();
        h.hit(21, Blocks.duo, false);
        h.hit(21, Blocks.duo, true);
        h.hit(21, Blocks.duo, false);
        h.append(new Frame(0));
        assertTrue(h.pending.isEmpty());
        assertEquals(1, h.frames.getLast().hits.size);
        assertTrue(h.frames.getLast().hits.first().destroyed());
        for(int i = 0; i < maxHits + 2; i++) h.hit(i, Blocks.duo, false);
        h.append(new Frame(15));
        assertEquals(maxHits, h.frames.getLast().hits.size);
        assertTrue(h.frames.getLast().limited);
        h.append(new Frame(30));
        assertFalse(h.frames.getLast().limited);
        assertTrue(h.frames.getLast().hits.isEmpty());
    }

    @Test
    void snapshotsDoNotFollowLiveUnitsOrTurrets(){
        var own = UnitTypes.dagger.spawn(Team.sharded, 32, 64);
        UnitTypes.dagger.spawn(Team.crux, 96, 80);
        world.tile(5, 6).setBlock(Blocks.duo, Team.sharded);
        world.tile(9, 6).setBlock(Blocks.duo, Team.crux);
        var gun = (TurretBuild)world.build(5, 6);
        var before = new Frame(0);
        before.capture(player.team());
        own.set(200, 200);
        gun.handleStack(Items.copper, 5, null);
        gun.wasShooting = true;
        var after = new Frame(15);
        after.capture(player.team());
        assertEquals(4, before.units.size);
        assertTrue(before.units.items[1] >= 0);
        assertTrue(before.units.items[3] < 0);
        assertEquals(32, before.positions.items[0]);
        assertEquals(200, after.positions.items[0]);
        assertEquals(2, before.buildings.size);
        assertEquals(empty, before.buildings.items[1] >>> 16);
        assertEquals(firing, after.buildings.items[1] >>> 16);
    }

    @Test
    void fogAndTeamChangeDoNotExposeEnemyHistory(){
        var h = new History();
        h.team = player.team();
        UnitTypes.dagger.spawn(Team.crux, 200, 200);
        state.rules.fog = true;
        var frame = new Frame(15);
        frame.capture(h.team);
        assertEquals(0, frame.units.size);
        h.hit(21, Blocks.duo, false);
        h.clear();
        assertNull(h.team);
        assertTrue(h.pending.isEmpty());
    }

    private Hit loss(int x, int y){
        return new Hit(Point2.pack(x, y), Blocks.copperWall, true);
    }

    @Test
    void incidentsGroupNearbyLossesAndSurviveTheReplayWindow(){
        var h = new History();
        for(int i = 0; i < 30; i++) h.append(new Frame(i * interval));
        Frame frame = new Frame(30 * interval);
        frame.hits.add(loss(3, 5), loss(4, 5), new Hit(Point2.pack(5, 5), Blocks.duo, true));
        frame.hits.add(new Hit(Point2.pack(30, 30), Blocks.duo, false));
        h.append(frame);
        h.incidents.record(h.frames, 5);
        assertEquals(1, h.incidents.entries.size());
        var saved = h.incidents.entries.getFirst();
        assertEquals(3, saved.count());
        assertSame(Blocks.duo, saved.loss().block());
        assertEquals(21, saved.clip().length);
        h.append(new Frame(5000));
        assertEquals(1, h.frames.size());
        assertEquals(450, saved.tick());
        assertEquals(1, h.incidents.entries.size());
        h.clear();
        assertTrue(h.incidents.entries.isEmpty());
    }

    @Test
    void separateWavesNeverMergeAndTheArchiveIsBounded(){
        var h = new History();
        for(int wave = 1; wave <= 10; wave++){
            Frame f = new Frame(wave * interval);
            f.hits.add(loss(2, 2));
            h.append(f);
            h.incidents.record(h.frames, wave);
        }
        assertEquals(BreachReview.maxIncidents, h.incidents.entries.size());
        assertEquals(10, h.incidents.entries.getFirst().wave());
        assertEquals(1, h.incidents.entries.getFirst().count());
    }

    @Test
    void distinguishesEmptyUnpoweredAndDisabledAtTimeOfLoss(){
        world.tile(5, 6).setBlock(Blocks.duo, Team.sharded);
        world.tile(6, 6).setBlock(Blocks.arc, Team.sharded);
        world.tile(7, 6).setBlock(Blocks.duo, Team.sharded);
        world.build(6, 6).power.status = 0f;
        world.build(7, 6).enabled = false;
        Frame before = new Frame(0);
        before.capture(player.team());
        world.build(5, 6).handleStack(Items.copper, 5, null);
        world.build(6, 6).power.status = 1f;
        world.build(7, 6).enabled = true;
        var report = new BreachReview(new BreachReview.Incident(new Frame[]{before, new Frame(15)}, loss(6, 7), 2, 1));
        assertNull(report.nearest);
        assertEquals(0, report.covering);
        assertEquals(Point2.pack(5, 6), report.dry.first());
        assertEquals(Point2.pack(6, 6), report.blackouts.first());
        assertEquals(Point2.pack(7, 6), report.disabled.first());
    }

    @Test
    void onlyCountsContinuousVisibleApproachAndSuitableTurrets(){
        world.tile(6, 6).setBlock(Blocks.arc, Team.sharded);
        world.build(6, 6).power.status = 1f;
        var unit = UnitTypes.flare.spawn(Team.crux, 70, 64);
        unit.elevation = 1f;
        Frame[] frames = new Frame[7];
        for(int i = 0; i < frames.length; i++){
            unit.set(70 - i, 64);
            frames[i] = new Frame(i * interval);
            if(i != 2) frames[i].capture(player.team());
        }
        var incident = new BreachReview.Incident(frames, loss(8, 8), 3, 1);
        var report = new BreachReview(incident);
        assertSame(UnitTypes.flare, report.nearest);
        assertEquals(3, report.path.size);
        assertEquals(0, report.covering);
        assertEquals(0.5f, report.gapSeconds);
        frames[4].limited = true;
        var partial = new BreachReview(incident);
        assertTrue(partial.partial);
        assertEquals(0f, partial.gapSeconds);
        frames[5].airborne.clear();
        assertEquals(1, new BreachReview(incident).covering);
    }

    @Test
    void missingPreLossSamplesDoNotInventAGap(){
        var report = new BreachReview(new BreachReview.Incident(new Frame[]{new Frame(0)}, loss(2, 2), 0, 1));
        assertTrue(report.insufficient);
        assertTrue(report.path.isEmpty());
        assertEquals(0f, report.gapSeconds);
    }
}
