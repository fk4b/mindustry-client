package mindustry.client.morj;

import mindustry.client.morj.WatchWindows.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static org.junit.jupiter.api.Assertions.*;

class EmergencyCameraTests{
    final Alerts alerts = new Alerts();
    final Team team = Team.sharded;

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    private Building own(Block block){
        return block.newBuilding().create(block, team);
    }

    @Test
    void onlyImportantFriendlyLossesOpenAView(){
        alerts.offer(Blocks.salvo.newBuilding().create(Blocks.salvo, Team.crux), team, 0);
        alerts.offer(own(Blocks.copperWall), team, 0);
        alerts.offer(own(Blocks.conveyor), team, 0);
        assertNull(alerts.take(team, 0, true));

        for(var block : new Block[]{Blocks.duo, Blocks.forceProjector, Blocks.combustionGenerator, Blocks.coreShard}){
            var b = own(block);
            b.set(40, 100);
            alerts.offer(b, team, 0);
            b.set(200, 300);
            var alert = alerts.take(team, 0, true);
            assertSame(block, alert.block());
            assertEquals(40f, alert.x());
            assertEquals(100f, alert.y());
            alerts.clear();
        }
    }

    @Test
    void sameFrameLossesCoalesceAndClosingDoesNotBypassCooldown(){
        alerts.offer(own(Blocks.duo), team, 30);
        alerts.offer(own(Blocks.coreShard), team, 30);
        alerts.offer(own(Blocks.forceProjector), team, 30);
        var alert = alerts.take(team, 30, true);
        assertSame(Blocks.coreShard, alert.block());
        assertFalse(alert.expired(629));
        assertTrue(alert.expired(630));
        assertTrue(alert.expired(29));
        alerts.offer(own(Blocks.duo), team, 1229);
        assertNull(alerts.take(team, 1229, true));
        alerts.offer(own(Blocks.duo), team, 1230);
        assertNotNull(alerts.take(team, 1230, true));
    }

    @Test
    void fullWindowListTeamSwitchAndDisableDiscardPendingViews(){
        alerts.offer(own(Blocks.salvo), team, 0);
        assertNull(alerts.take(team, 0, false));
        assertNull(alerts.take(team, 1, true));
        alerts.offer(own(Blocks.salvo), team, 2);
        assertNull(alerts.take(Team.crux, 2, true));
        assertNull(alerts.take(team, 3, true));
        alerts.offer(own(Blocks.salvo), team, 4);
        assertNull(alerts.take(null, 4, true));
        assertNull(alerts.take(team, 5, true));
        alerts.offer(own(Blocks.salvo), team, 6);
        assertNotNull(alerts.take(team, 6, true));
        alerts.clear();
        alerts.offer(own(Blocks.salvo), team, 0);
        assertNotNull(alerts.take(team, 0, true));
    }
}
