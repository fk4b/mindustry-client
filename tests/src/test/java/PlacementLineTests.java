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
