package mindustry.client.morj;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.input.*;
import arc.math.*;
import arc.scene.*;
import arc.scene.event.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.World;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

import java.util.Locale;

import static mindustry.Vars.*;

public final class WatchWindows{
    private static final int maxWindows = 3, textureWidth = 480, textureHeight = 270;
    private static final Seq<WatchWindow> windows = new Seq<>();
    private static int nextWindow;

    static{
        Events.on(WorldLoadEvent.class, e -> closeAll());
        Events.on(ResetEvent.class, e -> closeAll());
        Events.on(DisposeEvent.class, e -> closeAll());
    }

    private WatchWindows(){}

    public static void open(){
        if(!state.isGame() || world.width() == 0) return;
        if(windows.size >= maxWindows){
            ui.showInfoFade(Core.bundle.get("client.watch.limit"));
            return;
        }

        int slot = 0;
        for(; slot < maxWindows; slot++){
            int candidate = slot;
            if(!windows.contains(window -> window.slot == candidate)) break;
        }
        var window = new WatchWindow(slot);
        windows.add(window);
        ui.hudGroup.addChild(window);
        window.pack();
        float stepX = window.getWidth() + 10f, stepY = window.getHeight() + 10f;
        int columns = Math.max(1, (int)((ui.hudGroup.getWidth() - 24f) / stepX));
        window.setPosition(ui.hudGroup.getWidth() - window.getWidth() - 12f - (slot % columns) * stepX,
            ui.hudGroup.getHeight() - window.getHeight() - 70f - (slot / columns) * stepY);
        window.clamp();
    }

    public static void renderNext(){
        if(windows.isEmpty() || !ui.hudfrag.shown || world.width() == 0) return;
        // Independent limits per view. A slow main frame never causes a burst of catch-up renders.
        int fps = Core.settings.getInt("watchfps", 15);
        long now = Time.nanos();
        for(int i = 0; i < windows.size; i++){
            nextWindow %= windows.size;
            WatchWindow window = windows.get(nextWindow++);
            if(window.clock.due(now, fps)){
                window.capture();
                break;
            }
        }
    }

    static class CaptureClock{
        private int rate = -1;
        private long next;

        boolean due(long now, int fps){
            if(rate != fps){
                rate = fps;
                next = now;
            }
            if(fps <= 0) return true;
            if(now < next) return false;
            long period = 1_000_000_000L / fps;
            next = now - next >= period ? now + period : next + period;
            return true;
        }
    }

    public static boolean ownsScroll(){
        for(int i = 0; i < windows.size; i++){
            var canvas = windows.get(i).canvas;
            if(Core.scene.getHoverElement() == canvas || canvas.hasScroll()) return true;
        }
        return false;
    }

    private static void closeAll(){
        while(windows.any()) windows.peek().close();
        nextWindow = 0;
    }

    private static boolean visiblePlayer(Player other){
        return other.isAdded() && !other.dead() && !other.unit().inFogTo(player.team());
    }

    private static String displayName(Player other){
        return Strings.stripColors(other.name).replace('\n', ' ').replace('\r', ' ');
    }

    private static class WatchWindow extends Table{
        final CaptureClock clock = new CaptureClock();
        final int slot;
        final Camera view = new Camera();
        final Element canvas;
        final TextureRegion picture = new TextureRegion();
        @Nullable FrameBuffer buffer;
        @Nullable Player following;
        @Nullable BaseDialog playerPicker;
        float layoutWidth;

        WatchWindow(int slot){
            this.slot = slot;
            view.position.set(Core.camera.position);
            setViewWidth(Mathf.clamp(Core.camera.width * 0.65f, 96f, 480f));

            background(Tex.pane);
            touchable = Touchable.enabled;
            margin(4f);
            visible(() -> ui.hudfrag.shown);
            addCaptureListener(new InputListener(){
                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                    toFront();
                    return false;
                }
            });

            table(head -> {
                var grip = head.image(Icon.move).size(20f).padRight(4f).get();
                grip.touchable = Touchable.enabled;
                var title = head.label(this::title).growX().minWidth(0f).left().get();
                title.setFontScale(0.75f);
                title.setEllipsis(true);
                title.touchable = Touchable.enabled;
                var moveWindow = drag(true);
                grip.addListener(moveWindow);
                title.addListener(moveWindow);
                head.button(Icon.players, Styles.cleari, this::pickPlayer).size(28f).tooltip("@client.watch.follow");
                head.button(Icon.map, Styles.cleari, this::centerOnMainCamera).size(28f).tooltip("@client.watch.center");
                head.button(Icon.cancel, Styles.cleari, this::close).size(28f).tooltip("@client.watch.close");
            }).growX().row();

            canvas = new Element(){
                @Override
                public void draw(){
                    if(buffer == null) return;
                    Draw.color(Color.white, parentAlpha);
                    Draw.rect(picture, x + width / 2f, y + height / 2f, width, height);
                    Draw.color();
                }
            };
            canvas.touchable = Touchable.enabled;
            layoutWidth = canvasWidth();
            add(canvas).size(layoutWidth, layoutWidth * textureHeight / textureWidth).padTop(2f).row();
            canvas.addListener(drag(false));
            table(bar -> {
                bar.label(() -> viewTile()).growX().minWidth(0f).left().get().setFontScale(0.70f);
                bar.button("−", Styles.flatt, () -> zoom(1f)).size(34f, 25f).tooltip("@client.watch.zoomout");
                bar.button("+", Styles.flatt, () -> zoom(-1f)).size(34f, 25f).tooltip("@client.watch.zoomin");
            }).growX();

            update(() -> {
                float newWidth = canvasWidth();
                if(layoutWidth != newWidth){
                    layoutWidth = newWidth;
                    getCell(canvas).size(newWidth, newWidth * textureHeight / textureWidth);
                    pack();
                }
                clamp();
                if(Core.scene.getHoverElement() == canvas){
                    canvas.requestScroll();
                }else if(canvas.hasScroll()){
                    Core.scene.setScrollFocus(null);
                }
            });
        }

        private String title(){
            if(following == null) return Core.bundle.format("client.watch.title", slot + 1);
            return visiblePlayer(following) ? displayName(following)
                : Core.bundle.format("client.watch.waiting", displayName(following));
        }

        private String viewTile(){
            return World.toTile(view.position.x) + ", " + World.toTile(view.position.y);
        }

        private float canvasWidth(){
            return Mathf.clamp(ui.hudGroup.getWidth() - 16f, 140f, 320f);
        }

        private void clamp(){
            setPosition(Mathf.clamp(x, 0f, Math.max(0f, ui.hudGroup.getWidth() - getWidth())),
                Mathf.clamp(y, 0f, Math.max(0f, ui.hudGroup.getHeight() - getHeight())));
        }

        private InputListener drag(boolean moveWindow){
            return new InputListener(){
                float lastX, lastY;
                int activePointer = -1;

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                    if(button != KeyCode.mouseLeft || activePointer != -1) return false;
                    activePointer = pointer;
                    lastX = event.stageX;
                    lastY = event.stageY;
                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer){
                    if(activePointer != pointer) return;
                    float dx = event.stageX - lastX, dy = event.stageY - lastY;
                    lastX = event.stageX;
                    lastY = event.stageY;
                    if(moveWindow){
                        moveBy(dx, dy);
                        clamp();
                    }else{
                        following = null;
                        view.position.add(-dx * view.width / canvas.getWidth(), -dy * view.height / canvas.getHeight());
                        clampView();
                    }
                }

                @Override
                public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                    if(activePointer == pointer) activePointer = -1;
                }

                @Override
                public boolean scrolled(InputEvent event, float x, float y, float amountX, float amountY){
                    if(moveWindow) return false;
                    zoom(amountY);
                    return true;
                }
            };
        }

        private void setViewWidth(float width){
            view.width = width;
            view.height = width * textureHeight / textureWidth;
        }

        private void zoom(float amount){
            setViewWidth(Mathf.clamp(view.width * Mathf.pow(1.17f, amount), 64f, 1400f));
        }

        private void clampView(){
            view.position.clamp(0f, 0f, world.unitWidth(), world.unitHeight());
        }

        private void centerOnMainCamera(){
            following = null;
            view.position.set(Core.camera.position);
            clampView();
        }

        private void pickPlayer(){
            var dialog = new BaseDialog("@client.watch.follow");
            playerPicker = dialog;
            Table choices = new Table();
            var search = dialog.cont.field("", filter -> listPlayers(choices, filter, dialog)).growX().padBottom(6f);
            search.get().setMessageText(Core.bundle.get("players.search"));
            search.row();
            dialog.cont.pane(choices).width(320f).maxHeight(340f).growX().row();
            dialog.buttons.button("@client.watch.pin", () -> {
                following = null;
                dialog.hide();
            });
            dialog.addCloseButton();
            dialog.hidden(() -> playerPicker = null);
            listPlayers(choices, "", dialog);
            dialog.show();
        }

        private void listPlayers(Table choices, String filter, BaseDialog dialog){
            choices.clearChildren();
            String query = filter.toLowerCase(Locale.ROOT);
            for(Player other : Groups.player){
                if(!visiblePlayer(other)) continue;
                String name = displayName(other);
                if(!name.toLowerCase(Locale.ROOT).contains(query)) continue;
                choices.button(name, Styles.flatt, () -> {
                    if(visiblePlayer(other)) following = other;
                    dialog.hide();
                }).growX().height(40f).row();
            }
            if(!choices.hasChildren()) choices.add("@players.notfound").pad(10f);
        }

        void capture(){
            if(following != null){
                if(!following.isAdded()) following = null;
                else if(visiblePlayer(following)) view.position.set(following);
            }
            clampView();
            if(buffer == null){
                buffer = new FrameBuffer(textureWidth, textureHeight);
                buffer.getTexture().setFilter(Texture.TextureFilter.linear);
                picture.set(buffer.getTexture());
                picture.flip(false, true);
            }
            renderer.drawWatchView(view, buffer);
        }

        void close(){
            windows.remove(this);
            if(playerPicker != null) playerPicker.hide();
            if(canvas.hasScroll()) Core.scene.setScrollFocus(null);
            remove();
            if(buffer != null){
                buffer.dispose();
                buffer = null;
            }
        }
    }
}
