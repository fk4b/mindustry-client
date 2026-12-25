package test;

import arc.*;
import arc.graphics.*;
import arc.input.*;
import arc.math.geom.*;
import arc.mock.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.input.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

class DesktopCameraTests{
    final PlacementLineTests fixture = new PlacementLineTests();
    Camera originalCamera;
    float originalDelta;
    TestDesktop desktop;
    KeyboardDevice keys;
    Building processor;

    static class TestDesktop extends DesktopInput{
        @Override public boolean locked(){ return false; }

        boolean inspect(){
            commandMode = Core.input.keyDown(Binding.commandMode);
            return processorClicked();
        }

        void frame(){
            // Logic.update runs before Control.update.
            Spectate.INSTANCE.update();
            updateCamera(false, true, Core.input.keyDown(Binding.freecamModifier));
            Core.input.getKeyboard().postUpdate();
        }
    }

    @BeforeAll
    static void launch(){
        PlacementLineTests.launch();
    }

    @BeforeEach
    void setup(){
        fixture.setup();
        originalDelta = Time.delta;
        Time.delta = 1f;
        originalCamera = Core.camera;
        Core.camera = new Camera();
        Core.camera.width = 750f;
        Core.input = new MockInput(){
            @Override public int mouseX(){ return Core.graphics.getWidth() / 2 + 300; }
            @Override public int mouseY(){ return Core.graphics.getHeight() / 2; }
            @Override public Vec2 mouseWorld(){ return mouseReturn.set(40, 40); }
            @Override public boolean keyTap(KeyBind key){
                return key == Binding.detachCamera ? keyTap(KeyCode.f6) : super.keyTap(key);
            }
        };
        keys = Core.input.getKeyboard();
        desktop = new TestDesktop();
        world.tile(5, 5).setBlock(Blocks.microProcessor, player.team());
        processor = world.build(5, 5);
        // Headless tests have no Control to set the desktop flag on spectate.
        desktop.panning = true;
        Spectate.INSTANCE.spectate(processor);
        desktop.frame();
        assertTrue(Core.camera.position.within(processor, 0.01f));
    }

    @AfterEach
    void restore(){
        Spectate.INSTANCE.clear();
        Time.delta = originalDelta;
        Core.camera = originalCamera;
        fixture.restoreInput();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void heldPanMovesEveryFrameAndDoesNotSnapBackOnRelease(boolean smooth){
        Core.settings.put("returnonmove", true);
        Core.settings.put("smoothcamera", smooth);
        desktop.spectating = player.unit();
        keys.keyDown(KeyCode.d);
        keys.keyDown(KeyCode.mouseForward);
        for(int frame = 1; frame <= 8; frame++){
            desktop.frame();
            assertNull(Spectate.INSTANCE.getPos());
            assertNull(desktop.spectating);
            assertEquals(processor.x + frame * desktop.panSpeed, Core.camera.position.x, 0.001f);
        }
        keys.keyUp(KeyCode.mouseForward);
        keys.keyUp(KeyCode.d);
        desktop.frame();
        assertEquals(processor.x + 8 * desktop.panSpeed, Core.camera.position.x, 0.001f);

        keys.keyDown(KeyCode.mouseBack);
        desktop.frame();
        assertFalse(desktop.panning);
        if(smooth) assertTrue(Core.camera.position.x < processor.x + 8 * desktop.panSpeed);
        else assertTrue(Core.camera.position.within(player, 0.01f));
    }

    @Test
    void freecamAndDetachedMovementReleaseFocus(){
        keys.keyDown(KeyCode.altLeft);
        keys.keyDown(KeyCode.d);
        desktop.frame();
        desktop.frame();
        assertEquals(processor.x + 20f, Core.camera.position.x, 0.001f);
        assertNull(Spectate.INSTANCE.getPos());

        Spectate.INSTANCE.spectate(processor);
        keys.keyUp(KeyCode.altLeft);
        keys.keyDown(KeyCode.f6);
        desktop.frame();
        keys.keyUp(KeyCode.f6);
        desktop.frame();
        assertNull(Spectate.INSTANCE.getPos());
        assertEquals(processor.x + 2 * desktop.panSpeed, Core.camera.position.x, 0.001f);
    }

    @Test
    void movementOnlyCancelsOrdinarySpectatingWhenConfigured(){
        keys.keyDown(KeyCode.d);
        desktop.frame();
        assertSame(processor, Spectate.INSTANCE.getPos());
        Core.settings.put("returnonmove", true);
        desktop.frame();
        assertNull(Spectate.INSTANCE.getPos());
        assertFalse(desktop.panning);
        desktop.frame();
        assertTrue(Core.camera.position.within(player, 0.01f));
    }

    @Test
    void commandSelectionAndPanDoNotStealTheProcessorShortcut(){
        keys.keyDown(KeyCode.shiftLeft);
        keys.keyDown(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());
        assertTrue(desktop.commandMode);
        keys.postUpdate();
        keys.keyUp(KeyCode.shiftLeft);
        keys.keyDown(KeyCode.shiftRight);
        keys.keyUp(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());
        assertFalse(desktop.commandMode);

        keys.postUpdate();
        keys.keyDown(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());
        keys.postUpdate();
        keys.keyDown(KeyCode.mouseForward);
        keys.keyUp(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());

        keys.postUpdate();
        keys.keyUp(KeyCode.mouseForward);
        keys.keyDown(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());
        keys.postUpdate();
        keys.keyDown(KeyCode.altLeft);
        keys.keyUp(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());

        keys.postUpdate();
        keys.keyUp(KeyCode.altLeft);
        keys.keyDown(KeyCode.mouseLeft);
        assertFalse(desktop.inspect());
        keys.postUpdate();
        keys.keyUp(KeyCode.mouseLeft);
        assertTrue(desktop.inspect());
    }

    @Test
    void minimapAndResetClearOldTargets(){
        var target = new Vec2(90, 90);
        desktop.panCamera(target);
        desktop.frame();
        assertTrue(Core.camera.position.within(target, 0.01f));
        assertNull(Spectate.INSTANCE.getPos());

        Spectate.INSTANCE.spectate(processor);
        desktop.reset();
        assertNull(Spectate.INSTANCE.getPos());
        assertFalse(desktop.panning);
    }

    @Test
    void destroyedProcessorDoesNotPullCameraToOldTile(){
        processor.tile.remove();
        Core.camera.position.set(65f, 65f);
        Spectate.INSTANCE.update();
        assertNull(Spectate.INSTANCE.getPos());
        assertEquals(65f, Core.camera.position.x, 0.001f);
    }
}
