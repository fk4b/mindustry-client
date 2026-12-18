package test;

import arc.*;
import arc.struct.*;
import mindustry.client.navigation.*;
import mindustry.client.ui.AfkController;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class AfkTests{
    Settings previous;
    Seq<Item> ores;
    AfkController afk;

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void setup(){
        previous = Core.settings;
        Core.settings = new Settings();
        player = Player.create();
        player.team(Team.sharded);
        logic.reset();
        world.loadGenerator(16, 16, tiles -> {
            for(int x = 0; x < tiles.width; x++){
                for(int y = 0; y < tiles.height; y++){
                    tiles.set(x, y, new Tile(x, y, Blocks.sand, x == 12 ? Blocks.oreCopper : Blocks.air, Blocks.air));
                }
            }
        });
        state.set(State.playing);
        state.rules.unitCap = 10;
        world.tile(4, 4).setBlock(Blocks.coreShard, player.team());
        player.unit(UnitTypes.poly.spawn(player.team(), 8, 8));
        player.unit().resetController();
        ores = Seq.with(Items.copper);
        afk = new AfkController();
    }

    @AfterEach
    void cleanup(){
        Navigation.stopFollowing();
        Path.repeat = false;
        Core.settings = previous;
    }

    @Test
    void classicDoesNotTurnMiningBackOnAfterExit(){
        player.unit().health = 10f;
        afk.setEnabled(true);
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
        player.unit().mineTile = world.tile(12, 4);
        afk.setEnabled(false);
        afk.update(true, ores);
        assertNull(Navigation.currentlyFollowing);
        assertNull(player.unit().mineTile);
    }

    @Test
    void restoresPriorMiningPathAndRepeatMode(){
        MinePath manual = new MinePath(ores.copy(), 200, false, "");
        Navigation.follow(manual, false);
        afk.setEnabled(true);
        afk.update(true, ores);
        assertNotSame(manual, Navigation.currentlyFollowing);
        afk.setEnabled(false);
        assertSame(manual, Navigation.currentlyFollowing);
        assertFalse(Path.repeat);
    }

    @Test
    void smartWaitsForMaterialsAndHonorsBuildPause(){
        Core.settings.put("afk-smart", true);
        player.unit().plans.addLast(new BuildPlan(9, 8, 0, Blocks.copperWall));
        afk.setEnabled(true);
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
        player.core().items.add(Items.copper, 100);
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof BuildPath);
        afk.update(false, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
        assertEquals(1, player.unit().plans.size);
    }

    @Test
    void smartRepairsThenMinesAndStopsAtFullStorage(){
        Core.settings.put("afk-smart", true);
        player.core().damage(30f);
        afk.setEnabled(true);
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof RepairPath);
        player.core().heal();
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
        player.core().items.set(Items.copper, player.core().storageCapacity);
        afk.update(true, ores);
        assertNull(Navigation.currentlyFollowing);
    }

    @Test
    void smartRetreatsUntilHealed(){
        Core.settings.put("afk-smart", true);
        player.unit().health = player.unit().maxHealth * 0.4f;
        afk.setEnabled(true);
        afk.update(true, ores);
        Path retreat = Navigation.currentlyFollowing;
        assertSame(player.core(), retreat.next());
        player.unit().health = player.unit().maxHealth * 0.7f;
        afk.update(true, ores);
        assertSame(retreat, Navigation.currentlyFollowing);
        player.unit().health = player.unit().maxHealth * 0.9f;
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
    }

    @Test
    void smartRetreatSelectsAvailableRepairsAndFallsBackToCore(){
        Core.settings.put("afk-smart", true);
        player.unit().health = 10f;
        world.tile(8, 8).setBlock(Blocks.unitRepairTower, player.team());
        var station = world.build(8, 8);
        station.power.status = 1f;
        station.updateConsumption();
        afk.setEnabled(true);
        afk.update(true, ores);
        assertSame(player.core(), Navigation.currentlyFollowing.next());
        station.liquids.add(Liquids.ozone, 5f);
        station.updateConsumption();
        afk.update(true, ores);
        assertSame(station, Navigation.currentlyFollowing.next());
        station.enabled = false;
        afk.update(true, ores);
        assertSame(player.core(), Navigation.currentlyFollowing.next());
    }

    @Test
    void customOrderAndDisabledTasksAreRespected(){
        Core.settings.put("afk-smart", true);
        Core.settings.put("afk-order", "mine,retreat,repair,build");
        afk = new AfkController();
        afk.setEnabled(true);
        player.unit().health = 10f;
        afk.update(true, ores);
        assertTrue(Navigation.currentlyFollowing instanceof MinePath);
        Core.settings.put("afk-task-mine", false);
        afk.update(true, ores);
        assertSame(player.core(), Navigation.currentlyFollowing.next());
        Core.settings.put("afk-task-retreat", false);
        afk.update(true, ores);
        assertNull(Navigation.currentlyFollowing);
    }

    @Test
    void finishingOtherPathsDoesNotRepeatOldHandlers(){
        int[] calls = {0};
        Path first = new RepairPath();
        first.addListener(() -> calls[0]++);
        first.onFinish();
        new RepairPath().onFinish();
        assertEquals(1, calls[0]);
    }
}
