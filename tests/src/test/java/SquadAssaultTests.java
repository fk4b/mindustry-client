package mindustry.client.fallen;

import arc.math.geom.*;
import mindustry.ai.types.*;
import mindustry.client.fallen.SquadCommander.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class SquadAssaultTests{
    final Squad left = new Squad(0), right = new Squad(1), reserve = new Squad(2);
    final Squad[] groups = {left, right, reserve};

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
        for(Squad s : groups){
            s.line.add(72f, 80f);
            s.line.add(88f, 80f);
        }
    }

    @AfterEach
    void cleanup(){
        for(Squad s : groups) SquadCommander.dropOrders(s);
    }

    Unit add(Squad s, float x, float y){
        Unit u = UnitTypes.dagger.spawn(player.team(), x, y);
        u.controller(new CommandAI());
        Member m = new Member(u.id);
        m.slotX = m.slotY = 80f;
        s.members.add(m);
        return u;
    }

    @Test
    void allAssignedSquadsMustBeReadyAtTheMomentOfLaunch(){
        add(left, 120f, 120f);
        add(reserve, 80f, 80f);
        SquadCommander.stage(left, new Vec2(120f, 120f), 400f, 120f);
        assertFalse(SquadCommander.launch(groups));
        for(int i = 0; i < 4; i++) add(right, i < 2 ? 300f : 20f, 120f);
        Unit last = add(right, 20f, 120f);
        SquadCommander.stage(right, new Vec2(300f, 120f), 300f, 400f);
        assertEquals(2, right.inPosition);
        assertEquals(5, right.available);
        assertFalse(SquadCommander.launch(groups));
        assertEquals(120f, left.members.first().slotX);

        last.set(300f, 120f);
        assertTrue(SquadCommander.launch(groups));
        assertEquals(120f + 8f * tilesize, left.members.first().slotX);
        assertEquals(120f + 8f * tilesize, right.members.first().slotY);
        assertEquals(80f, reserve.members.first().slotX);
        assertEquals(80f, reserve.members.first().slotY);
        assertFalse(SquadCommander.launch(groups));
    }

    @Test
    void losingTheThirdSquadBlocksLaunchUntilItsRouteIsRemoved(){
        add(left, 80f, 80f);
        add(right, 80f, 80f);
        Unit last = add(reserve, 80f, 80f);
        for(Squad s : groups) SquadCommander.stage(s, new Vec2(80f, 80f), 96f, 80f);
        last.remove();
        assertFalse(SquadCommander.launch(groups));
        assertEquals(80f, left.members.first().slotX);
        reserve.unstage();
        assertTrue(SquadCommander.launch(groups));
        assertEquals(96f, left.members.first().slotX);
        assertEquals(96f, right.members.first().slotX);
        assertEquals(80f, reserve.members.first().slotX);
    }

    @Test
    void cancellingARevisedRouteLeavesTheLineAtItsNewRallyPoint(){
        add(left, 100f, 100f);
        add(right, 80f, 80f);
        SquadCommander.stage(left, new Vec2(140f, 140f), 60f, 60f);
        SquadCommander.stage(left, new Vec2(100f, 100f), 400f, 400f);
        SquadCommander.stage(right, new Vec2(80f, 80f), 300f, 300f);
        for(Squad s : groups) s.unstage();
        assertFalse(SquadCommander.launch(groups));
        assertEquals(100f, left.members.first().slotX);
        assertEquals(100f, left.members.first().slotY);
        assertEquals(92f, left.line.get(0));
        assertEquals(108f, left.line.get(2));
    }
}
