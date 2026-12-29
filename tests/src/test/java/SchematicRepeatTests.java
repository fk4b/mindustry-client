package test;

import arc.math.geom.Point2;
import mindustry.client.ClientVars;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.input.SchematicRepeat;
import org.junit.jupiter.api.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class SchematicRepeatTests{
    final PlacementLineTests fixture = new PlacementLineTests();
    PlacementLineTests.TestInput input;

    @BeforeAll
    static void launch(){
        PlacementLineTests.launch();
    }

    @BeforeEach
    void setup(){
        fixture.setup();
        input = fixture.input;
    }

    @AfterEach
    void restore(){
        fixture.restoreInput();
    }

    @Test
    void oneFlushOneUndoAndOriginalSelectionSurvives(){
        var first = new BuildPlan(2, 2, 0, Blocks.conveyor);
        input.selectPlans.add(first, new BuildPlan(3, 2, 0, Blocks.conveyor));
        var drag = SchematicRepeat.begin(input, 2, 2);
        drag.update(8, 3);
        assertEquals(8, input.selectPlans.size);
        assertTrue(player.unit().plans.isEmpty());
        drag.finish(true);
        assertEquals(2, input.selectPlans.size);
        assertSame(first, input.selectPlans.first());
        assertEquals(8, player.unit().plans.size);
        for(int i = 0; i < 8; i++) assertEquals(2 + i, player.unit().plans.get(i).x);
        assertEquals(8, input.undoBuildPlacement());
        assertEquals(0, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
    }

    @Test
    void changeAxisAndCancelMultiblocks(){
        input.selectPlans.add(new BuildPlan(8, 8, 0, Blocks.copperWallLarge));
        var drag = SchematicRepeat.begin(input, 8, 8);
        drag.update(9, 2);
        assertEquals(4, input.selectPlans.size);
        assertEquals(2, input.selectPlans.peek().y);
        drag.update(4, 9);
        assertEquals(3, input.selectPlans.size);
        assertEquals(4, input.selectPlans.peek().x);
        assertEquals(8, input.selectPlans.peek().y);
        drag.finish(false);
        assertEquals(1, input.selectPlans.size);
        assertTrue(player.unit().plans.isEmpty());
        assertEquals(0, input.undoBuildPlacement());
    }

    @Test
    void rotatedAndMirroredLinksRemainRelative(){
        var local = new PlacementLineTests.TestInput(){
            @Override protected int schemOriginX(){ return 6; }
            @Override protected int schemOriginY(){ return 6; }
        };
        local.selectPlans.add(new BuildPlan(6, 6, 0, Blocks.itemBridge, new Point2(2, 0)),
            new BuildPlan(8, 6, 0, Blocks.itemBridge));
        local.flipPlans(local.selectPlans, true);
        local.rotatePlans(local.selectPlans, 1);
        var drag = SchematicRepeat.begin(local, 6, 6);
        drag.update(6, 12);
        drag.finish(true);
        var plans = player.unit().plans;
        assertEquals(6, plans.size);
        for(int i = 0; i < 3; i++){
            var source = plans.get(i * 2);
            assertEquals(6 + i * 3, source.y);
            assertEquals(new Point2(0, -2), source.config);
            assertEquals(source.y - 2, plans.get(i * 2 + 1).y);
            assertEquals(local.selectPlans.first().rotation, source.rotation);
        }
    }

    @Test
    void skipsWholeCopiesAndRechecksOnRelease(){
        input.selectPlans.add(new BuildPlan(2, 3, 0, Blocks.conveyor), new BuildPlan(3, 3, 0, Blocks.conveyor));
        world.tile(5, 3).setBlock(Blocks.router, player.team());
        var queued = new BuildPlan(6, 3, 0, Blocks.conveyor);
        player.unit().addBuild(queued);
        ClientVars.frozenPlans.add(new BuildPlan(9, 3, 0, Blocks.copperWall));
        var drag = SchematicRepeat.begin(input, 2, 3);
        drag.update(10, 3);
        assertEquals(4, input.selectPlans.count(p -> p.cachedValid));
        world.tile(10, 3).setBlock(Blocks.conveyor, player.team(), 2);
        drag.finish(true);
        assertEquals(3, player.unit().plans.size);
        assertSame(queued, player.unit().plans.first());
        assertEquals(2, input.undoBuildPlacement());
        assertEquals(1, ClientVars.frozenPlans.size);
        assertTrue(ClientVars.configs.isEmpty());
    }

    @Test
    void clipsAtMapEdgeEvenWhenFrozenAndCapsLongDrags(){
        input.isFreezeQueueing = true;
        input.selectPlans.add(new BuildPlan(13, 3, 0, Blocks.copperWallLarge));
        var drag = SchematicRepeat.begin(input, 13, 3);
        drag.update(100000, 3);
        assertTrue(input.selectPlans.size <= 256);
        drag.finish(true);
        assertEquals(1, ClientVars.frozenPlans.size);
        assertEquals(13, ClientVars.frozenPlans.first().x);
        assertEquals(1, input.undoBuildPlacement());
    }

    @Test
    void rejectsTerrainAndOverlappingTemplates(){
        input.selectPlans.add(new BuildPlan(6, 6, 0, Blocks.sand));
        assertNull(SchematicRepeat.begin(input, 6, 6));
        input.selectPlans.clear();
        input.selectPlans.add(new BuildPlan(6, 6, 0, Blocks.copperWallLarge), new BuildPlan(7, 7, 0, Blocks.conveyor));
        assertNull(SchematicRepeat.begin(input, 6, 6));
        assertEquals(2, input.selectPlans.size);
    }
}
