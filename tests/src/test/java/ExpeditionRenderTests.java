package test;

import arc.*;
import arc.files.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.geom.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.payloads.*;
import org.junit.jupiter.api.*;

import java.util.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/** Counts sprite submissions with real draw methods. No OpenGL context or FPS assumptions. */
class ExpeditionRenderTests{
    record Quad(TextureRegion region, float z, float x, float y){}
    static class Recorder extends Batch{
        final List<Quad> quads = new ArrayList<>();

        protected void draw(TextureRegion region, float x, float y, float ox, float oy, float w, float h, float angle){
            quads.add(new Quad(region, z, x + ox, y + oy));
        }

        protected void draw(Texture texture, float[] vertices, int offset, int count){
            fail("Unexpected vertex submission");
        }

        protected void flush(){}
    }

    static TextureRegion sprite(int side){
        Texture texture = new Texture(){};
        texture.width = texture.height = Math.max(1, side);
        return new TextureRegion(texture){
            @Override
            public boolean found(){
                return side > 0;
            }
        };
    }

    Batch original;
    Recorder recorder;
    boolean wasDetailed;
    TextureRegion copper;

    @BeforeAll
    static void launch(){
        ApplicationTests.launchApplication(false);
    }

    @BeforeEach
    void start(){
        logic.reset();
        original = Core.batch;
        Core.batch = recorder = new Recorder();
        wasDetailed = Lod.l2;
        copper = Items.copper.fullIcon;
        Items.copper.fullIcon = sprite(32);
        world.loadGenerator(32, 32, tiles -> tiles.fill());
    }

    @AfterEach
    void finish(){
        Core.batch = original;
        Lod.l2 = wasDetailed;
        Items.copper.fullIcon = copper;
        logic.reset();
    }

    @Test
    void plastaniumTrayAndVanillaCargoShareTheMainTexture(){
        var sprites = new Fi("sprites");
        var regions = new TextureAtlas.TextureAtlasData(sprites.child("sprites.aatls"), sprites, false).getRegions();
        var tray = regions.find(r -> r.name.equals("plastanium-conveyor-stack"));
        assertNotNull(tray);
        for(var item : List.of("item-copper", "item-lead", "item-silicon")){
            var cargo = regions.find(r -> r.name.equals(item));
            assertNotNull(cargo, item);
            assertSame(tray.page, cargo.page, item);
        }
    }

    @Test
    void fiveHundredLoadedBeltsBatchTraysBelowCargoAndKeepMovingIcons(){
        DataAssetTests.loadContent(ContentType.block, "null-conveyor", "type: StackConveyor\nspeed: 0.125");
        var belt = (StackConveyor)content.block("dp-null-conveyor");
        belt.glowRegion = sprite(0);
        belt.stackRegion = sprite(32);
        var build = (StackConveyor.StackConveyorBuild)belt.newBuilding().create(belt, Team.sharded);
        build.draw();
        assertTrue(recorder.quads.isEmpty());
        build.items.add(Items.copper, 10);
        build.lastItem = Items.copper;
        build.cooldown = 0.5f;
        Lod.l2 = true;
        for(int i = 0; i < 500; i++){
            Tile source = world.tile(1 + i % 25, 1 + i / 25);
            build.link = source.pos();
            build.set(source.worldx() + tilesize, source.worldy());
            build.draw();
        }
        assertEquals(1000, recorder.quads.size());
        recorder.quads.sort(Comparator.comparingDouble(Quad::z));
        for(int i = 0; i < 500; i++){
            var tray = recorder.quads.get(i);
            var item = recorder.quads.get(i + 500);
            assertSame(belt.stackRegion, tray.region());
            assertSame(Items.copper.fullIcon, item.region());
            assertTrue(tray.z() < item.z() && item.z() < Layer.block);
            assertEquals(tray.x(), item.x(), 0.001f);
            assertEquals(tray.y(), item.y(), 0.001f);
        }
        recorder.quads.clear();
        Lod.l2 = false;
        build.draw();
        assertEquals(1, recorder.quads.size());
        assertSame(Items.copper.fullIcon, recorder.quads.get(0).region());
        assertEquals(build.x - tilesize / 2f, recorder.quads.get(0).x(), 0.001f);
    }

    @Test
    void bakedGaitDrawsOnceButOffsetTreadsRetainBothSides(){
        DataAssetTests.loadContent(ContentType.unit, "nc-monolith", "type: tank");
        UnitType type = content.unit("dp-nc-monolith");
        TankUnit tank = (TankUnit)type.create(Team.sharded);
        tank.rotation = 90f;
        type.treadRegion = sprite(1);
        type.treadFrames = 2;
        type.treadRects = new Rect[]{new Rect(-244, -244, 488, 488)};
        type.treadRegions = new TextureRegion[][]{{sprite(488), sprite(488)}};
        tank.treadTime = 3;
        type.drawTank(tank);
        assertEquals(1, recorder.quads.size());
        assertSame(type.treadRegions[0][1], recorder.quads.get(0).region());
        recorder.quads.clear();
        type.treadRects[0].x += 40;
        type.drawTank(tank);
        assertEquals(2, recorder.quads.size());
        assertEquals(20f, Math.abs(recorder.quads.get(0).x() - recorder.quads.get(1).x()), 0.001f);
    }

    @Test
    void overviewKeepsThePayloadAndDirection(){
        DataAssetTests.loadContent(ContentType.block, "payload-conveyor-huge", "type: PayloadConveyor\nsize: 4");
        var belt = (PayloadConveyor)content.block("dp-payload-conveyor-huge");
        belt.teamRegion = sprite(0);
        belt.region = sprite(128);
        belt.topRegion = sprite(128);
        belt.edgeRegion = sprite(128);
        var build = (PayloadConveyor.PayloadConveyorBuild)belt.newBuilding().create(belt, Team.sharded);
        build.tile = world.tile(8, 8);
        build.set(build.tile.worldx(), build.tile.worldy());
        build.progress = belt.moveTime / 2f;
        var icon = sprite(32);
        build.item = new UnitPayload(null){
            @Override
            public void draw(){
                Draw.rect(icon, 0, 0);
            }
        };
        Lod.l2 = false;
        build.draw();
        var overview = recorder.quads;
        assertEquals(1, overview.stream().filter(q -> q.region() == belt.topRegion).count());
        assertSame(icon, overview.get(overview.size() - 1).region());
        int size = overview.size();
        overview.clear();
        Lod.l2 = true;
        build.draw();
        assertTrue(overview.size() > size);
        assertSame(icon, overview.get(overview.size() - 1).region());
    }
}
