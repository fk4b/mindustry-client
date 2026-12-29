package mindustry.client.fallen;

import arc.math.geom.*;
import mindustry.ai.types.*;
import mindustry.client.fallen.SquadCommander.*;
import mindustry.client.fallen.SquadDefense.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class SquadDefenseTests{
    final Squad squad = new Squad(0);

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void setup(){
        player = Player.create();
        player.team(Team.sharded);
        logic.reset();
        world.loadGenerator(64, 64, tiles -> {
            for(int x = 0; x < tiles.width; x++){
                for(int y = 0; y < tiles.height; y++){
                    tiles.set(x, y, new Tile(x, y, Blocks.sand, Blocks.air, Blocks.air));
                }
            }
        });
        state.set(State.playing);
        state.rules.unitCap = 20;
        squad.line.add(72f, 80f);
        squad.line.add(88f, 80f);
        for(int i = 0; i < 10; i++){
            Unit u = UnitTypes.dagger.spawn(player.team(), 40 + i * 36, 80);
            u.controller(new CommandAI());
            Member m = new Member(u.id);
            m.slotX = m.slotY = 80f;
            squad.members.add(m);
        }
    }

    @AfterEach
    void cleanup(){
        SquadCommander.dropOrders(squad);
    }

    Ambush trap(){
        return new Ambush(200, 40, 200, 120, 400, 80);
    }

    @Test
    void onlyCrossingTheActualSegmentCounts(){
        var trap = trap();
        assertTrue(trap.crosses(100, 80, 300, 80));
        assertTrue(trap.crosses(300, 80, 100, 80));
        assertFalse(trap.crosses(100, 180, 300, 180));
        assertFalse(trap.crosses(200, 30, 200, 130));
        assertFalse(trap.crosses(100, 80, 200, 80));
        assertFalse(trap.crosses(100, 80, 110, 75));
        var enemy = UnitTypes.dagger.spawn(Team.crux, 145, 80);
        assertFalse(trap.crossed());
        enemy.set(200, 180);
        assertFalse(trap.crossed());
        enemy.set(245, 80);
        assertFalse(trap.crossed());
    }

    @Test
    void ignoresFriendsNewEnemiesAndLostSight(){
        var friend = UnitTypes.dagger.spawn(player.team(), 145, 80);
        SquadCommander.arm(squad, trap());
        friend.set(230, 80);
        var enemy = UnitTypes.dagger.spawn(Team.crux, 220, 80);
        assertFalse(SquadCommander.defend(squad, 30));
        state.rules.fog = true;
        enemy.set(170, 80);
        assertFalse(SquadCommander.defend(squad, 60));
        state.rules.fog = false;
        assertFalse(SquadCommander.defend(squad, 90));
        assertNotNull(squad.ambush);
        assertEquals(80f, squad.members.first().slotX);
    }

    @Test
    void crossingLaunchesAnAmbushOnceEvenInContactRange(){
        var enemy = UnitTypes.dagger.spawn(Team.crux, 145, 80);
        SquadCommander.arm(squad, trap());
        assertFalse(SquadCommander.defend(squad, 30));
        enemy.set(200, 80);
        assertFalse(SquadCommander.defend(squad, 60));
        enemy.set(220, 80);
        assertTrue(SquadCommander.defend(squad, 90));
        assertNull(squad.ambush);
        assertEquals(80 + 8f * tilesize, squad.members.first().slotX);
        assertEquals(400f, squad.advanceX);
        enemy.set(140, 80);
        assertFalse(SquadCommander.defend(squad, 120));
        assertEquals(80 + 8f * tilesize, squad.members.first().slotX);
    }

    @Test
    void pressureMovesTheFrontThenCalmRestoresItsSlots(){
        var front = new Front(440, 200, 40, 40);
        SquadCommander.guard(squad, front, 0);
        assertFalse(front.engaged);
        assertEquals(2, squad.members.count(m -> m.slotX < 120f));
        var enemy = UnitTypes.dagger.spawn(Team.crux, 60, 110);
        SquadCommander.defend(squad, 30);
        assertTrue(front.engaged);
        assertTrue(squad.members.count(m -> m.slotX < 120f) >= 6);
        for(Member m : squad.members) assertTrue(front.area.contains(m.slotX, m.slotY));
        enemy.set(420, 160);
        SquadCommander.defend(squad, 60);
        assertTrue(squad.members.count(m -> m.slotX < 120f) >= 6);
        SquadCommander.defend(squad, 150);
        assertTrue(squad.members.count(m -> m.slotX > 360f) >= 6);
        enemy.remove();
        SquadCommander.defend(squad, 180);
        assertTrue(front.engaged);
        SquadCommander.defend(squad, 330);
        assertFalse(front.engaged);
        assertEquals(2, squad.members.count(m -> m.slotX > 360f));
    }

    @Test
    void verticalZoneIgnoresOutsideAndInvisibleEnemies(){
        var front = new Front(64, 40, 128, 440);
        UnitTypes.dagger.spawn(Team.crux, 130, 120);
        assertFalse(front.update(0));
        UnitTypes.dagger.spawn(Team.crux, 104, 385);
        state.rules.fog = true;
        assertFalse(front.update(30));
        state.rules.fog = false;
        assertTrue(front.update(60));
        var p = new Vec2();
        front.point(0.5f, p);
        assertTrue(p.y > 360f && front.area.contains(p));
        assertFalse(front.update(300));
    }

    @Test
    void modesAreExclusiveAndAssaultTakesPrecedence(){
        SquadCommander.arm(squad, trap());
        SquadCommander.guard(squad, new Front(40, 64, 400, 144), 0);
        assertNull(squad.ambush);
        assertNotNull(squad.front);
        SquadCommander.arm(squad, trap());
        assertNull(squad.front);
        SquadCommander.stage(squad, new Vec2(200f, 200f), 400f, 200f);
        assertTrue(squad.staged);
        assertNull(squad.ambush);
        assertNull(squad.front);
        SquadCommander.dropOrders(squad);
        SquadCommander.arm(squad, trap());
        squad.clear();
        assertNull(squad.ambush);
        assertNull(squad.front);
        assertFalse(squad.staged);
    }
}
