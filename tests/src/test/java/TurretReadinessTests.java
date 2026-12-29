package test;

import mindustry.client.fallen.TurretReadiness.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import org.junit.jupiter.api.*;

import static mindustry.Vars.*;
import static mindustry.client.fallen.TurretReadiness.*;
import static org.junit.jupiter.api.Assertions.*;

class TurretReadinessTests{
    @BeforeAll
    static void launch(){
        // The reference reload times below are for vanilla blocks, without mods from earlier suites.
        ApplicationTests.launchApplication();
    }

    @BeforeEach
    void reset(){
        logic.reset();
    }

    private TurretBuild turret(Block block){
        return (TurretBuild)block.newBuilding().create(block, Team.sharded);
    }

    @Test
    void mixedAmmoUsesEachReloadRateAndNeverReordersStacks(){
        var gun = turret(Blocks.duo);
        assertTrue(empty(gun));
        gun.handleItem(null, Items.copper);
        gun.handleItem(null, Items.graphite);
        var top = gun.ammo.peek();
        assertFalse(empty(gun));
        float seconds = (2 * 20f + 4 * 20f / 0.8f) / 60f;
        assertEquals(seconds, estimate(gun).seconds(), 0.001f);
        gun.applyBoost(2f, 60f);
        assertEquals(seconds / 2f, estimate(gun).seconds(), 0.001f);
        // A probe that calls TurretBuild.hasAmmo() would swap these two stacks.
        top.amount = 0;
        assertFalse(empty(gun));
        assertEquals(20f / 60f, estimate(gun).seconds(), 0.001f);
        assertSame(top, gun.ammo.peek());
    }

    @Test
    void burstConsumptionAndFiniteCoolant(){
        var gun = turret(Blocks.salvo);
        gun.handleStack(Items.copper, 4, null);
        // Four copper give 20 ammo units. Four bullets per burst consume four units.
        float ticks = 5 * 29f;
        assertEquals(ticks / 60f, estimate(gun).seconds(), 0.001f);
        gun.liquids.add(Liquids.water, 1f);
        assertEquals((ticks - Liquids.water.heatCapacity * ((Turret)gun.block).coolantMultiplier) / 60f,
            estimate(gun).seconds(), 0.001f);
        assertEquals(1f, gun.liquids.currentAmount());
        assertEquals(20, gun.totalAmmo);
    }

    @Test
    void noPowerIsDifferentFromNotEnoughAmmoForOneShot(){
        var gun = turret(Blocks.foreshadow);
        gun.handleStack(Items.surgeAlloy, 4, null);
        assertTrue(empty(gun));
        assertEquals(Status.empty, estimate(gun).status());
        gun.handleItem(null, Items.surgeAlloy);
        assertFalse(empty(gun));
        assertEquals(Status.nopower, estimate(gun).status());
        gun.power.status = 1f;
        assertEquals(200f / 60f, estimate(gun).seconds(), 0.001f);
        gun.enabled = false;
        assertEquals(Status.disabled, estimate(gun).status());
    }

    @Test
    void liquidAndContinuousTurretsUseDifferentConsumptionRules(){
        var wave = turret(Blocks.wave);
        assertTrue(empty(wave));
        wave.liquids.add(Liquids.water, 5f);
        assertFalse(empty(wave));
        assertEquals((int)(5f * wave.peekAmmo().ammoMultiplier) * 3f / 60f, estimate(wave).seconds(), 0.001f);

        var beam = turret(Blocks.sublimate);
        beam.liquids.add(Liquids.ozone, 30f);
        beam.updateTile(); // activate the continuous beam's minimum reserve
        assertFalse(empty(beam));
        assertEquals(2f, estimate(beam).seconds(), 0.001f);
        assertEquals(30f, beam.liquids.currentAmount());
    }

    @Test
    void powerTurretsReportTheirActualLimitingInput(){
        var arc = turret(Blocks.arc);
        assertFalse(empty(arc));
        assertEquals(Status.nopower, estimate(arc).status());
        arc.power.status = 0.5f;
        assertEquals(Status.power, estimate(arc).status());
        var afflict = turret(Blocks.afflict);
        afflict.power.status = 1f;
        assertEquals(Status.noheat, estimate(afflict).status());

        var lustre = turret(Blocks.lustre);
        lustre.power.status = 1f;
        assertEquals(Status.noliquid, estimate(lustre).status());
        lustre.liquids.add(Liquids.nitrogen, 12f);
        assertEquals(2f, estimate(lustre).seconds(), 0.001f);
    }
}
