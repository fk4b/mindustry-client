package mindustry.client.fallen;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.Time;
import mindustry.client.fallen.AutoDrillPlacer.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.production.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class AutoDrillTests{
    Settings oldSettings;

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void setup(){
        player = Player.create();
        player.team(Team.sharded);
        logic.reset();
        world.loadGenerator(64, 48, tiles -> {
            for(int x = 0; x < tiles.width; x++){
                for(int y = 0; y < tiles.height; y++){
                    tiles.set(x, y, new Tile(x, y, Blocks.sand, Blocks.air, Blocks.air));
                }
            }
        });
        state.set(State.playing);
        state.rules.unitCap = 10;
        Unit builder = UnitTypes.alpha.spawn(Team.sharded, 8, 8);
        player.unit(builder);
        builder.resetController();
        oldSettings = Core.settings;
        Core.settings = new Settings();
        Core.settings.put("autodrill-conveyor", Blocks.conveyor.name);
    }

    @AfterEach
    void teardown(){
        AutoDrillPlacer.stop();
        Core.settings = oldSettings;
    }

    void ore(int x, int y, int size){
        for(int i = x; i < x + size; i++){
            for(int j = y; j < y + size; j++) world.tile(i, j).setOverlay(Blocks.oreCopper);
        }
        AutoDrillPlacer.hoverVein(world.tile(x + size / 2, y + size / 2));
        assertTrue(AutoDrillPlacer.availableBlocks());
    }

    Layout plan(int x, int y){
        Layout l = AutoDrillPlacer.compute((Drill)Blocks.mechanicalDrill, world.tile(x, y));
        assertNotNull(l);
        assertTrue(l.route > 0, "route missing");
        assertTrue(AutoDrillPlacer.stillValid(l));
        return l;
    }

    @Test
    void bridgeRouteTakesItemsFromBeltAndBridgeCollectors(){
        ore(3, 4, 2);
        Core.settings.put("autodrill-bridge", true);
        Layout belts = plan(13, 3);
        BuildPlan first = belts.plans.get(belts.conveyors);
        assertSame(Blocks.itemBridge, first.block);
        assertEquals(1, Math.abs(belts.end.x - first.x) + Math.abs(belts.end.y - first.y));
        assertEquals(-1, belts.output.config);
        Core.settings.put("autodrill-transport-bridge", true);
        Layout bridges = plan(13, 3);
        BuildPlan next = bridges.plans.get(bridges.conveyors);
        assertEquals(new Point2(next.x - bridges.end.x, next.y - bridges.end.y), bridges.end.config);
        bridges.end.config = -1;
        assertFalse(AutoDrillPlacer.stillValid(bridges));
    }

    @Test
    void detourAvoidsForeignBeltFacingEmptyBridgeEntrance(){
        ore(3, 4, 2);
        for(int x = 8; x <= 10; x++){
            for(int y = 0; y < world.height(); y++) world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded);
        }
        Layout before = plan(13, 3);
        world.tile(7, 2).setBlock(Blocks.conveyor, Team.sharded, 1);
        assertFalse(AutoDrillPlacer.stillValid(before));
        Layout l = plan(13, 3);
        assertFalse(l.plans.contains(p -> p.x == 7 && p.y == 3));
        assertTrue(l.plans.contains(p -> p.block == Blocks.itemBridge && p.x == 7));
    }

    @Test
    void planningAccountsForOtherQueuedBelts(){
        ore(3, 4, 2);
        Core.settings.put("autodrill-bridge", true);
        Layout l = plan(13, 3);
        player.unit().plans.addLast(new BuildPlan(6, 2, 1, Blocks.conveyor));
        assertFalse(AutoDrillPlacer.stillValid(l));
        Layout newRoute = plan(13, 3);
        assertFalse(newRoute.plans.contains(p -> p.x == 6 && p.y == 3));
    }

    @Test
    void noPartialPlacementWhenOutputIsBlocked(){
        ore(3, 4, 2);
        for(int x = 8; x <= 11; x++){
            for(int y = 0; y < world.height(); y++) world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded);
        }
        Layout l = AutoDrillPlacer.compute((Drill)Blocks.mechanicalDrill, world.tile(13, 3));
        assertFalse(AutoDrillPlacer.stillValid(l));
        Core.settings.put("autodrill-route", false);
        Layout fieldOnly = AutoDrillPlacer.compute((Drill)Blocks.mechanicalDrill, world.tile(13, 3));
        assertTrue(AutoDrillPlacer.stillValid(fieldOnly));
    }

    @Test
    void largeVeinHasIndependentOutputsOnlyWhenEnabled(){
        ore(6, 8, 24);
        Layout one = plan(52, 20);
        assertEquals(1, one.lines);
        Core.settings.put("autodrill-multi", true);
        Core.settings.put("autodrill-lines", 3);
        Layout many = plan(52, 20);
        assertEquals(3, many.lines);
        assertTrue(many.rate > one.rate);
        IntSet used = new IntSet();
        for(Layout lane : many.lanes){
            assertEquals(52, lane.output.x);
            assertEquals(0, lane.output.rotation);
            assertTrue(Math.abs(20 - lane.output.y) <= 1);
            assertTrue(lane.drills > 0);
            for(BuildPlan p : lane.plans){
                for(Tile t : p.tile().getLinkedTilesAs(p.block, new Seq<>())) assertTrue(used.add(t.pos()));
            }
        }
        Core.settings.put("autodrill-multi", false);
        assertEquals(1, plan(52, 20).lines);
    }

    @Test
    void everyDrillDeliversToStorage(){
        ore(6, 8, 24);
        world.tile(52, 20).setBlock(Blocks.vault, Team.sharded);
        Core.settings.put("autodrill-multi", true);
        Core.settings.put("autodrill-bridge", true);
        Layout l = plan(52, 20);
        assertEquals(2, l.lines);
        for(BuildPlan p : l.plans){
            p.tile().setBlock(p.block, Team.sharded, p.rotation);
            if(p.config instanceof Point2 link){
                ((ItemBridgeBuild)p.build()).link = Point2.pack(p.x + link.x, p.y + link.y);
            }
        }
        // Feed one copper per drill and run the actual transfer logic without mining more.
        for(BuildPlan p : l.plans) p.build().updateProximity();
        for(BuildPlan p : l.plans) if(p.block instanceof Drill) p.build().offload(Items.copper);
        for(int tick = 0; tick < 2000; tick++){
            Time.update();
            for(BuildPlan p : l.plans){
                if(p.block instanceof Drill) p.build().dump();
                else p.build().update();
            }
        }
        assertEquals(l.drills, world.build(52, 20).items.get(Items.copper));
    }

    @Test
    void separateBridgeRoutesReachDifferentInputsOnSameBuilding(){
        ore(6, 8, 24);
        world.tile(52, 20).setBlock(Blocks.vault, Team.sharded);
        Core.settings.put("autodrill-multi", true);
        Core.settings.put("autodrill-bridge", true);
        Layout l = plan(52, 20);
        assertEquals(2, l.lines);
        assertNotEquals(l.lanes.first().output.tile(), l.lanes.peek().output.tile());
        for(Layout lane : l.lanes) assertSame(world.build(52, 20), lane.receiver);
        world.tile(52, 20).setAir();
        assertFalse(AutoDrillPlacer.stillValid(l));
    }
}
