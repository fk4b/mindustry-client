package test;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.client.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.Unit;
import mindustry.world.Build;
import mindustry.world.blocks.ConstructBlock;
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
    void matchingBlockWithoutBuildEventsAndUnrelatedPlansAreUntouched(){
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

    private BuildPlan beginNext(Unit builder){
        var plan = player.unit().plans.first();
        Build.beginPlace(builder, plan.block, player.team(), plan.x, plan.y, plan.rotation, null);
        assertTrue(plan.build() instanceof ConstructBlock.ConstructBuild);
        return plan;
    }

    private void finish(BuildPlan plan, Unit builder){
        // A non-null config avoids the local config lookup, which needs a graphical Control.
        ConstructBlock.constructFinish(plan.tile(), plan.block, builder, (byte)plan.rotation, player.team(), 0);
        assertSame(plan.block, plan.tile().block());
    }

    @Test
    void undoLineIncludesAssistedCompletedAndInProgressBlocks(){
        input.drag(2, 2, 5, 2);
        var completed = beginNext(player.unit());
        finish(completed, UnitTypes.alpha.create(player.team()));
        player.unit().validatePlans();
        var started = beginNext(player.unit());
        var queue = player.unit().plans;

        assertEquals(4, input.undoBuildPlacement());
        assertEquals(2, queue.size);
        assertNotNull(queue.find(p -> p.breaking && p.samePos(completed)));
        assertNotNull(queue.find(p -> p.breaking && p.samePos(started)));
        assertSame(Blocks.conveyor, completed.tile().block());
        assertTrue(started.build() instanceof ConstructBlock.ConstructBuild);
        assertEquals(2, input.playerPlanTree.totalObjects);
        assertEquals(0, input.undoBuildPlacement());
    }

    @Test
    void finishingSomeoneElsesBuildDoesNotClaimIt(){
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.conveyor)));
        finish(beginNext(UnitTypes.alpha.create(player.team())), player.unit());
        player.unit().validatePlans();
        assertEquals(0, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
    }

    @Test
    void completedMultiblockQueuesOneBreakThatSurvivesDeconstructionStart(){
        input.flushPlans(Seq.with(new BuildPlan(6, 6, 0, Blocks.copperWallLarge)));
        var plan = beginNext(player.unit());
        finish(plan, player.unit());
        // Undo before the next tick removes the completed placement from the queue.
        assertEquals(1, input.undoBuildPlacement());
        var queue = player.unit().plans;
        assertEquals(1, queue.size);
        var removal = queue.first();
        assertTrue(removal.breaking && removal.samePos(plan));
        Build.beginBreak(player.unit(), player.team(), plan.x, plan.y);
        assertTrue(plan.build() instanceof ConstructBlock.ConstructBuild);
        player.unit().validatePlans();
        assertSame(removal, queue.first());
    }

    @Test
    void queuedUndoDoesNotBreakAnIdenticalReplacement(){
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.conveyor)));
        var plan = beginNext(player.unit());
        finish(plan, player.unit());
        player.unit().validatePlans();
        assertEquals(1, input.undoBuildPlacement());
        assertTrue(player.unit().plans.first().breaking);
        plan.tile().setBlock(plan.block, player.team(), plan.rotation);
        player.unit().validatePlans();
        assertTrue(player.unit().plans.isEmpty());
    }

    @Test
    void resetForgetsCompletedPlacements(){
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.conveyor)));
        finish(beginNext(player.unit()), player.unit());
        player.unit().validatePlans();
        input.reset();
        assertEquals(0, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
    }

    @Test
    void builderDismantlesOnlyTheLastCompletedSchematic(){
        state.rules.infiniteResources = state.rules.instantBuild = true;
        var unit = player.unit();
        unit.updateBuilding(true);
        input.flushPlans(Seq.with(new BuildPlan(2, 2, 0, Blocks.conveyor, 0)));
        unit.updateBuildLogic();
        unit.validatePlans();
        input.flushPlans(Seq.with(new BuildPlan(5, 5, 1, Blocks.conveyor, 0), new BuildPlan(5, 6, 0, Blocks.router, 0)));
        unit.updateBuildLogic();
        unit.validatePlans();
        assertTrue(unit.plans.isEmpty());
        assertSame(Blocks.conveyor, world.tile(5, 5).block());
        assertSame(Blocks.router, world.tile(5, 6).block());

        assertEquals(2, input.undoBuildPlacement());
        unit.updateBuildLogic();
        unit.validatePlans();
        assertTrue(unit.plans.isEmpty());
        assertSame(Blocks.air, world.tile(5, 5).block());
        assertSame(Blocks.air, world.tile(5, 6).block());
        assertSame(Blocks.conveyor, world.tile(2, 2).block());
        assertEquals(1, input.undoBuildPlacement());
    }

    @Test
    void upgradeDoesNotDemolishEitherTheUpgradeOrAnEarlierBuild(){
        input.flushPlans(Seq.with(new BuildPlan(2, 2, 0, Blocks.conveyor)));
        finish(beginNext(player.unit()), player.unit());
        player.unit().validatePlans();
        world.tile(4, 4).setBlock(Blocks.conveyor, player.team());
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.titaniumConveyor)));
        finish(beginNext(player.unit()), player.unit());
        player.unit().validatePlans();
        assertEquals(0, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
        assertEquals(1, input.undoBuildPlacement());
        assertEquals(2, player.unit().plans.first().x);
    }

    @Test
    void staleTargetBeforeValidationLeavesNoCachedOrder(){
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.conveyor)));
        var plan = beginNext(player.unit());
        finish(plan, player.unit());
        input.lastPlans.addLast(plan);
        plan.tile().setBlock(plan.block, player.team(), plan.rotation);
        assertEquals(0, input.undoBuildPlacement());
        assertTrue(player.unit().plans.isEmpty());
        assertTrue(input.lastPlans.isEmpty());
        assertEquals(0, input.playerPlanTree.totalObjects);
    }

    @Test
    void turretTrackingDoesNotInvalidateUndo(){
        input.flushPlans(Seq.with(new BuildPlan(4, 4, 0, Blocks.duo)));
        var plan = beginNext(player.unit());
        finish(plan, player.unit());
        player.unit().validatePlans();
        plan.build().rotation = 1;
        assertEquals(1, input.undoBuildPlacement());
        plan.build().rotation = 2;
        player.unit().validatePlans();
        assertTrue(player.unit().plans.first().breaking);
    }

    @Test
    void avoidRotatedTargetsAndOverlappingActiveOrFrozenOrders(){
        input.flushPlans(Seq.with(new BuildPlan(2, 2, 0, Blocks.conveyor),
            new BuildPlan(4, 4, 0, Blocks.conveyor), new BuildPlan(6, 6, 0, Blocks.copperWallLarge)));
        for(int i = 0; i < 3; i++){
            finish(beginNext(player.unit()), player.unit());
            player.unit().validatePlans();
        }
        world.tile(2, 2).build.rotation = 1;
        var manualBreak = new BuildPlan(4, 4);
        player.unit().plans.addLast(manualBreak);
        var frozen = new BuildPlan(7, 7, 0, Blocks.copperWall);
        ClientVars.frozenPlans.add(frozen);

        assertEquals(0, input.undoBuildPlacement());
        assertEquals(1, player.unit().plans.size);
        assertSame(manualBreak, player.unit().plans.first());
        assertSame(frozen, ClientVars.frozenPlans.first());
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
