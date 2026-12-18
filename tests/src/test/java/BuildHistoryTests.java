package test;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.client.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import org.junit.jupiter.api.*;
import java.util.concurrent.LinkedBlockingDeque;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class BuildHistoryTests{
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
        input.block = Blocks.conveyor;
    }

    @AfterEach
    void restore(){
        fixture.restoreInput();
    }

    @Test
    void lineAndSchematicAreSeparateActions(){
        input.drag(2, 2, 10, 2);
        input.flushPlans(Seq.with(new BuildPlan(2, 5, 0, Blocks.router), new BuildPlan(3, 5, 1, Blocks.conveyor)));
        assertEquals(2, input.undoBuildPlacement());
        assertEquals(9, player.unit().plans.size);
        assertEquals(9, input.playerPlanTree.totalObjects);
        assertEquals(9, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
        assertTrue(input.lastPlans.isEmpty());
        assertEquals(0, input.playerPlanTree.totalObjects);
        assertEquals(0, input.undoBuildPlacement());
    }

    @Test
    void completedAndUnrelatedPlansAreUntouched(){
        input.drag(2, 2, 5, 2);
        var queue = player.unit().plans;
        queue.removeFirst();
        world.tile(2, 2).setBlock(Blocks.conveyor, player.team(), 0);
        queue.removeFirst();
        BuildPlan manual = new BuildPlan(3, 2, 1, Blocks.titaniumConveyor);
        queue.add(manual);
        assertEquals(2, input.undoBuildPlacement());
        assertSame(Blocks.conveyor, world.tile(2, 2).block());
        assertEquals(1, queue.size);
        assertSame(manual, queue.first());
    }

    @Test
    void undoReplacementRestoresOldPlanInOrder(){
        input.drag(2, 2, 6, 2);
        var prev = player.unit().plans.get(2);
        input.flushPlans(Seq.with(new BuildPlan(4, 2, 0, Blocks.titaniumConveyor)));
        assertEquals(1, input.undoBuildPlacement());
        assertSame(prev, player.unit().plans.get(2));
        assertEquals(5, input.undoBuildPlacement());
    }

    @Test
    void undoBridgeExtensionPreservesQueuedCorner(){
        input.block = Blocks.itemBridge;
        input.drag(2, 2, 10, 2);
        BuildPlan corner = player.unit().plans.last();
        input.drag(10, 2, 10, 9);
        assertEquals(new Point2(0, 4), corner.config);
        assertTrue(input.undoBuildPlacement() > 0);
        assertEquals(3, player.unit().plans.size);
        assertSame(corner, player.unit().plans.last());
        assertNull(corner.config);
    }

    @Test
    void undoAlsoRemovesUnsentBridgeConfig(){
        Runnable unrelated = () -> {};
        ClientVars.configs.add(unrelated);
        input.block = Blocks.itemBridge;
        world.tile(2, 2).setBlock(Blocks.itemBridge, player.team());
        input.drag(2, 2, 6, 2);
        assertEquals(2, ClientVars.configs.size());
        assertTrue(input.undoBuildPlacement() > 0);
        assertEquals(1, ClientVars.configs.size());
        assertSame(unrelated, ClientVars.configs.peek());
    }

    @Test
    void undoIgnoresUnrelatedRequestsDuringPlacement(){
        var old = ClientVars.configs;
        Runnable unrelated = () -> {};
        ClientVars.configs = new LinkedBlockingDeque<>(){
            @Override public boolean add(Runnable request){
                super.add(unrelated);
                return super.add(request);
            }
        };
        try{
            input.block = Blocks.itemBridge;
            world.tile(2, 2).setBlock(Blocks.itemBridge, player.team());
            input.drag(2, 2, 6, 2);
            assertEquals(2, ClientVars.configs.size());
            assertTrue(input.undoBuildPlacement() > 0);
            assertEquals(1, ClientVars.configs.size());
            assertSame(unrelated, ClientVars.configs.peek());
        }finally{
            ClientVars.configs = old;
        }
    }

    @Test
    void undoFrozenPlansAndDisableHistory(){
        input.drag(2, 2, 5, 2);
        input.updatePreview(2, 5, 6, 5);
        input.flushPlans(input.linePlans, true, false, true);
        assertEquals(5, input.undoBuildPlacement());
        assertTrue(ClientVars.frozenPlans.isEmpty());
        assertEquals(4, player.unit().plans.size);
        Core.settings.put("buildhistory", false);
        input.drag(2, 6, 5, 6);
        Core.settings.put("buildhistory", true);
        assertEquals(0, input.undoBuildPlacement());
        assertEquals(8, player.unit().plans.size);
    }

    @Test
    void cancellingCrossingsRemovesDeferredPlans(){
        for(int y = 3; y <= 9; y++) world.tile(6, y).setBlock(Blocks.conduit, player.team(), 1);
        input.block = Blocks.plastaniumConveyor;
        for(int i = 0; i < 2; i++){
            input.drag(3, 6, 9, 6);
            assertTrue(input.linePlans.contains(p -> p.breaking && p.config instanceof BuildPlan));
            if(i == 0){
                assertTrue(input.undoBuildPlacement() > 0);
            }else{
                PlastaniumCrossings.cancelPending();
                player.unit().clearBuilding();
            }
            world.tile(6, 6).setAir();
            Events.fire(EventType.Trigger.update);
            assertTrue(player.unit().plans.isEmpty());
            world.tile(6, 6).setBlock(Blocks.conduit, player.team(), 1);
        }
    }
}
