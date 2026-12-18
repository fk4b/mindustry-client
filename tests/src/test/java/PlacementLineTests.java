package test;

import arc.*;
import arc.input.*;
import arc.math.geom.*;
import arc.mock.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.input.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.ItemBridge.*;
import org.junit.jupiter.api.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class PlacementLineTests{
    static class TestInput extends InputHandler{
        TestInput(){
            initQuadtrees();
        }

        @Override
        public void useSchematic(Schematic schematic, boolean checkHidden){}

        void updatePreview(int x1, int y1, int x2, int y2){
            updateLine(x1, y1, x2, y2);
        }

        void drag(int x1, int y1, int x2, int y2){
            updatePreview(x1, y1, x2, y2);
            flushPlans(linePlans);
        }
    }

    TestInput input;
    Input originalInput;
    Settings originalSettings;

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void setup(){
        player = Player.create();
        player.team(Team.sharded);
        logic.reset();
        ClientVars.configs.clear();
        ClientVars.frozenPlans.clear();
        world.loadGenerator(16, 16, tiles -> {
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
        // Headless tests have no Control. flushPlans indexes the plans in the test input.
        builder.resetController();
        assertFalse(player.dead());
        input = new TestInput();
        input.block = Blocks.itemBridge;
        originalInput = Core.input;
        originalSettings = Core.settings;
        Core.settings = new Settings();
        Core.settings.defaults("blockreplace", true);
    }

    @AfterEach
    void restoreInput(){
        Core.input = originalInput;
        Core.settings = originalSettings;
    }

    void holdCtrl(Block block){
        input.block = block;
        Core.input = new MockInput(){
            @Override
            public boolean keyDown(KeyBind key){
                return key == Binding.diagonalPlacement;
            }
        };
    }

    int turns(int x, int y, int endX, int endY){
        input.updatePreview(x, y, endX, endY);
        var plans = input.linePlans;
        assertEquals(x, plans.first().x);
        assertEquals(y, plans.first().y);
        assertEquals(endX, plans.peek().x);
        assertEquals(endY, plans.peek().y);
        int turns = 0;
        for(int i = 1; i < plans.size; i++){
            BuildPlan prev = plans.get(i - 1), cur = plans.get(i);
            assertEquals(1, Math.abs(prev.x - cur.x) + Math.abs(prev.y - cur.y));
            assertEquals(Tile.relativeTo((float)prev.x, prev.y, cur.x, cur.y), prev.rotation);
            if(cur.rotation != prev.rotation) turns++;
        }
        return turns;
    }

    @Test
    void snappedEndpointIgnoresBeltUnderCursor(){
        input.block = Blocks.conveyor;
        world.tile(10, 3).setBlock(input.block, Team.sharded, 2);
        input.updatePreview(2, 2, 10, 3);
        assertEquals(2, input.linePlans.peek().y);
        assertEquals(0, input.linePlans.peek().rotation);
        world.tile(10, 2).setBlock(input.block, Team.sharded, 1);
        input.updatePreview(2, 2, 10, 3);
        assertEquals(1, input.linePlans.peek().rotation);
    }

    @Test
    void reverseConveyorsInsteadOfBridgingOverThem(){
        input.block = Blocks.conveyor;
        for(int x = 5; x <= 7; x++){
            world.tile(x, 2).setBlock(Blocks.conveyor, Team.sharded, 0);
        }
        input.drag(10, 2, 2, 2);
        assertEquals(9, input.linePlans.size);
        assertEquals(9, player.unit().plans.size);
        for(BuildPlan plan : player.unit().plans){
            assertSame(Blocks.conveyor, plan.block);
            assertEquals(2, plan.rotation);
            if(plan.x >= 5 && plan.x <= 7) assertTrue(plan.isRotation(player.team()));
        }
    }

    @Test
    void ctrlDragReversesDuctsAlongSecondLeg(){
        state.rules.planet = Planets.sun;
        holdCtrl(Blocks.duct);
        world.tile(10, 4).setBlock(Blocks.duct, Team.sharded, 3);
        assertEquals(1, turns(2, 2, 10, 7));
        BuildPlan plan = input.linePlans.find(p -> p.x == 10 && p.y == 4);
        assertTrue(plan.isRotation(player.team()));
        assertEquals(1, plan.rotation);
    }

    @Test
    void reverseConveyorAtEndOfDrag(){
        input.block = Blocks.titaniumConveyor;
        world.tile(2, 7).setBlock(input.block, Team.sharded, 3);
        input.drag(2, 2, 2, 7);
        assertEquals(1, input.linePlans.peek().rotation);
        assertEquals(7, player.unit().plans.last().y);
        assertTrue(player.unit().plans.last().isRotation(player.team()));
    }

    @Test
    void sideConnectionKeepsExistingOutputDirection(){
        input.block = Blocks.conveyor;
        world.tile(2, 7).setBlock(input.block, Team.sharded, 0);
        input.updatePreview(2, 2, 2, 7);
        assertEquals(0, input.linePlans.peek().rotation);
    }

    @Test
    void perpendicularConveyorStillUsesJunctionAndWallStillNeedsBridge(){
        input.block = Blocks.conveyor;
        world.tile(4, 2).setBlock(Blocks.conveyor, Team.sharded, 1);
        world.tile(8, 2).setBlock(Blocks.copperWall, Team.sharded);
        input.updatePreview(2, 2, 10, 2);
        assertSame(Blocks.junction, input.linePlans.find(p -> p.x == 4).block);
        assertFalse(input.linePlans.contains(p -> p.x == 8));
        assertEquals(2, input.linePlans.count(p -> p.block == Blocks.itemBridge));
    }

    @Test
    void ctrlFallsBackWhenOldLoopDoesNotReachCursor(){
        int[][] loop = {{2, 2, 0}, {3, 2, 1}, {3, 3, 2}, {2, 3, 3}, {10, 2, 0}};
        for(int[] p : loop) world.tile(p[0], p[1]).setBlock(Blocks.conveyor, Team.sharded, p[2]);
        for(int[] p : loop) world.build(p[0], p[1]).onProximityUpdate();
        holdCtrl(Blocks.titaniumConveyor);
        input.updatePreview(2, 2, 10, 2);
        assertEquals(10, input.linePlans.peek().x);
        assertEquals(2, input.linePlans.peek().y);
        input.updatePreview(2, 2, 2, 3);
        assertEquals(4, input.linePlans.size); // Keep the original chain when it does reach the target.
    }

    @Test
    void smartRoutesCycleDistinctPathsWithoutChangingQueue(){
        holdCtrl(Blocks.conveyor);
        assertEquals(1, turns(2, 2, 10, 7));
        assertEquals(0, input.conveyorRouteCount());
        assertFalse(input.nextConveyorRoute());
        Core.settings.put("smartconveyorroutes", true);
        assertEquals(1, turns(2, 2, 10, 7));
        assertTrue(input.linePlans.contains(p -> p.x == 10 && p.y == 2));
        int count = input.conveyorRouteCount();
        assertTrue(count >= 3);
        var routes = new java.util.HashSet<String>();
        boolean staircase = false;
        for(int i = 1; i <= count; i++){
            if(turns(2, 2, 10, 7) > 2) staircase = true;
            assertEquals(i, input.conveyorRouteIndex());
            StringBuilder route = new StringBuilder();
            for(BuildPlan plan : input.linePlans) route.append(Point2.pack(plan.x, plan.y)).append(',');
            assertTrue(routes.add(route.toString()));
            if(i == 2) assertTrue(input.linePlans.contains(p -> p.x == 2 && p.y == 7));
            assertTrue(input.nextConveyorRoute());
        }
        assertTrue(staircase);
        assertEquals(1, input.conveyorRouteIndex());
        assertTrue(player.unit().plans.isEmpty());
        assertTrue(ClientVars.configs.isEmpty());

        assertTrue(input.nextConveyorRoute());
        assertEquals(1, turns(2, 2, 11, 6));
        assertTrue(input.linePlans.contains(p -> p.x == 2 && p.y == 6));
        input.resetConveyorRoute();
        assertEquals(1, turns(2, 2, 11, 6));
        assertTrue(input.linePlans.contains(p -> p.x == 11 && p.y == 2));
        holdCtrl(Blocks.conduit);
        input.updatePreview(2, 2, 11, 6);
        assertEquals(0, input.conveyorRouteCount());
    }

    @Test
    void smartRoutesOfferClearSidestepsAndSkipBlockedBends(){
        Core.settings.put("smartconveyorroutes", true);
        holdCtrl(Blocks.conveyor);
        world.tile(6, 3).setBlock(Blocks.copperWall, Team.sharded);
        assertEquals(0, turns(10, 2, 2, 2));
        assertEquals(2, input.conveyorRouteCount());
        assertTrue(input.nextConveyorRoute());
        assertEquals(3, turns(10, 2, 2, 2));
        assertTrue(input.linePlans.contains(p -> p.x == 6 && p.y == 1));
        assertEquals(2, input.linePlans.peek().rotation);
        input.drag(10, 2, 2, 2);
        assertNotNull(player.unit().plans.find(p -> p.x == 6 && p.y == 1));
    }

    @Test
    void smartRoutesAvoidWallsAndKeepStraightOutputsOnBothAxes(){
        Core.settings.put("smartconveyorroutes", true);
        holdCtrl(Blocks.conveyor);
        world.tile(7, 7).setBlock(Blocks.copperWall, Team.sharded);
        int[][] drags = {{2, 7, 12, 7}, {7, 2, 7, 12}, {12, 7, 2, 7}, {7, 12, 7, 2}};
        for(int dir = 0; dir < drags.length; dir++){
            int[] p = drags[dir];
            input.resetConveyorRoute();
            input.updatePreview(p[0], p[1], p[2], p[3]);
            int count = input.conveyorRouteCount();
            assertTrue(count >= 2);
            for(int i = 1; i <= count; i++){
                turns(p[0], p[1], p[2], p[3]);
                assertEquals(i, input.conveyorRouteIndex());
                assertEquals(dir, input.linePlans.peek().rotation);
                assertFalse(input.linePlans.contains(plan -> plan.x == 7 && plan.y == 7));
                assertTrue(input.nextConveyorRoute());
            }
        }
    }

    @Test
    void ctrlConveyorsTurnOnceAlongLongerAxis(){
        state.rules.planet = Planets.sun; // Mixed tech for Serpulo and Erekir belts.
        for(Block block : new Block[]{Blocks.conveyor, Blocks.titaniumConveyor, Blocks.armoredConveyor,
            Blocks.plastaniumConveyor, Blocks.duct, Blocks.armoredDuct, Blocks.surgeConveyor}){
            assertTrue(Build.validPlaceIgnoreUnits(block, player.team(), 3, 2, -1, true, true), block.name);
            holdCtrl(block);
            assertEquals(1, turns(2, 2, 10, 7), block.name);
            assertTrue(input.linePlans.contains(p -> p.x == 10 && p.y == 2));
            assertEquals(1, turns(10, 10, 6, 2), block.name);
            assertTrue(input.linePlans.contains(p -> p.x == 10 && p.y == 2));
            assertEquals(1, turns(10, 2, 2, 10), block.name);
            assertEquals(0, turns(2, 2, 2, 10), block.name);
            assertEquals(0, turns(2, 2, 2, 2), block.name);
        }
    }

    @Test
    void ctrlModeSwitchAndNormalDrag(){
        input.block = Blocks.conveyor;
        assertEquals(0, turns(2, 2, 10, 2));
        input.updatePreview(2, 2, 10, 7);
        assertEquals(2, input.linePlans.peek().y);
        holdCtrl(Blocks.conveyor);
        for(boolean pathfinding : new boolean[]{true, false}){
            Core.settings.put("conveyorpathfinding", pathfinding);
            Core.settings.put("rightangleconveyors", false);
            assertTrue(turns(2, 2, 10, 7) > 1);
            Core.settings.put("rightangleconveyors", true);
            assertEquals(1, turns(2, 2, 10, 7));
        }
        holdCtrl(Blocks.conduit);
        assertTrue(turns(2, 2, 10, 7) > 1);
    }

    @Test
    void ctrlConveyorsTryOtherCornerThenDetour(){
        holdCtrl(Blocks.conveyor);
        world.tile(10, 2).setBlock(Blocks.copperWall, Team.sharded);
        assertEquals(1, turns(2, 2, 10, 7));
        assertTrue(input.linePlans.contains(p -> p.x == 2 && p.y == 7));
        world.tile(2, 7).setBlock(Blocks.copperWall, Team.sharded);
        assertTrue(turns(2, 2, 10, 7) >= 2);
        assertFalse(input.linePlans.contains(p -> p.tile().block() == Blocks.copperWall));
    }

    @Test
    void reverseBuiltBridgeClearsOnlyTheBackLink(){
        for(Block block : new Block[]{Blocks.itemBridge, Blocks.phaseConveyor, Blocks.bridgeConduit, Blocks.phaseConduit}){
            input.block = block;
            world.tile(2, 2).setBlock(block, Team.sharded);
            world.tile(6, 2).setBlock(block, Team.sharded);
            var a = (ItemBridgeBuild)world.build(2, 2);
            var b = (ItemBridgeBuild)world.build(6, 2);
            a.link = b.pos();
            input.updatePreview(6, 2, 2, 2);
            assertTrue(ClientVars.configs.isEmpty());
            assertEquals(b.pos(), a.link);
            input.flushPlans(input.linePlans);
            while(!ClientVars.configs.isEmpty()) ClientVars.configs.remove().run();
            assertEquals(-1, a.link, block.name);
            assertEquals(a.pos(), b.link, block.name);
            assertTrue(((ItemBridge)block).linkValid(b.tile, a.tile), block.name);

            a.link = Point2.pack(2, 6);
            input.drag(6, 2, 2, 2);
            assertTrue(ClientVars.configs.isEmpty());
            assertEquals(Point2.pack(2, 6), a.link);
        }
    }

    @Test
    void reverseQueuedBridgeUpdatesBothEnds(){
        input.drag(2, 2, 6, 2);
        input.drag(6, 2, 2, 2);
        assertEquals(2, player.unit().plans.size);
        assertEquals(-1, player.unit().plans.first().config);
        assertEquals(new Point2(-4, 0), player.unit().plans.last().config);
    }

    @Test
    void freezeDefersBridgeChangesUntilThawed(){
        world.tile(2, 2).setBlock(Blocks.itemBridge, Team.sharded);
        world.tile(6, 2).setBlock(Blocks.itemBridge, Team.sharded);
        var existing = (ItemBridgeBuild)world.build(2, 2);
        existing.link = Point2.pack(6, 2);
        input.updatePreview(2, 2, 2, 6);
        input.flushPlans(input.linePlans, true, false, true);
        assertEquals(2, ClientVars.frozenPlans.size);
        assertTrue(ClientVars.configs.isEmpty());
        assertTrue(player.unit().plans.isEmpty());
        ClientVars.frozenPlans.clear();
        assertEquals(Point2.pack(6, 2), existing.link);
        input.flushPlans(input.linePlans, true, false, true);
        input.flushPlans(ClientVars.frozenPlans.copy(), false, false, true);
        assertTrue(ClientVars.frozenPlans.isEmpty());
        assertEquals(1, player.unit().plans.size);
        assertEquals(1, ClientVars.configs.size());
        ClientVars.configs.remove().run();
        assertEquals(Point2.pack(2, 6), existing.link);
    }

    @Test
    void jumpOverQueuedReceivingEnd(){
        input.drag(6, 2, 6, 6);
        BuildPlan receiver = player.unit().plans.last();
        input.drag(2, 6, 10, 6);
        assertFalse(input.linePlans.contains(p -> p.x == 6));
        assertNull(receiver.config);
        assertEquals(new Point2(0, 4), player.unit().plans.first().config);
        assertEquals(10, input.linePlans.peek().x);
    }

    @Test
    void extendQueuedBridgeAtCorner(){
        input.drag(2, 2, 10, 2);
        var plans = player.unit().plans;
        assertEquals(3, plans.size);
        BuildPlan corner = plans.last();
        input.updatePreview(10, 2, 10, 9);
        assertNull(corner.config);
        input.flushPlans(input.linePlans);
        assertEquals(5, plans.size);
        assertSame(corner, plans.get(2));
        assertEquals(new Point2(0, 4), plans.get(2).config);
        assertEquals(new Point2(0, 3), plans.get(3).config);
    }

    @Test
    void finishAtQueuedBridgeKeepsOutgoingLink(){
        input.drag(10, 2, 10, 9);
        input.drag(2, 2, 10, 2);
        var plans = player.unit().plans;
        assertEquals(5, plans.size);
        assertEquals(new Point2(0, 4), plans.find(p -> p.x == 10 && p.y == 2).config);
    }

    @Test
    void bridgeOverBlockedTilesUsesExistingFreeEndpoint(){
        for(int x = 3; x <= 9; x++){
            world.tile(x, 2).setBlock(x == 6 ? Blocks.itemBridge : Blocks.copperWall, Team.sharded);
        }
        input.drag(2, 2, 10, 2);
        assertEquals(3, input.linePlans.size);
        assertEquals(new Point2(4, 0), input.linePlans.first().config);
        assertEquals(new Point2(4, 0), input.linePlans.get(1).config);
        assertEquals(1, ClientVars.configs.size());
        ClientVars.configs.remove().run();
        assertEquals(Point2.pack(10, 2), ((ItemBridgeBuild)world.build(6, 2)).link);
    }

    @Test
    void jumpOverQueuedCrossing(){
        input.drag(6, 2, 6, 6);
        input.drag(2, 2, 10, 2);
        assertEquals(new Point2(0, 4), player.unit().plans.first().config);
        assertFalse(input.linePlans.contains(p -> p.x == 6));
        for(int i = 0; i < input.linePlans.size - 1; i++){
            BuildPlan from = input.linePlans.get(i), to = input.linePlans.get(i + 1);
            assertEquals(new Point2(to.x - from.x, 0), from.config);
        }
    }

    @Test
    void crossingDoesNotRedirectWorkingBridge(){
        world.tile(6, 2).setBlock(Blocks.itemBridge, Team.sharded);
        world.tile(6, 6).setBlock(Blocks.itemBridge, Team.sharded);
        ItemBridgeBuild crossing = (ItemBridgeBuild)world.build(6, 2);
        crossing.link = Point2.pack(6, 6);
        input.drag(2, 2, 10, 2);
        assertFalse(input.linePlans.contains(p -> p.x == 6));
        assertTrue(ClientVars.configs.isEmpty());
        assertEquals(Point2.pack(6, 6), crossing.link);
    }

    @Test
    void extendQueuedLiquidAndPhaseBridges(){
        for(Block block : new Block[]{Blocks.bridgeConduit, Blocks.phaseConduit, Blocks.phaseConveyor}){
            input.block = block;
            input.drag(6, 6, 6, 9);
            input.drag(6, 9, 3, 9);
            assertEquals(3, player.unit().plans.size, block.name);
            assertEquals(new Point2(-3, 0), player.unit().plans.get(1).config, block.name);
            player.unit().plans.clear();
            input.playerPlanTree.clear();
        }
    }
}
