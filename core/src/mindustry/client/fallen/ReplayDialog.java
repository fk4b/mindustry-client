package mindustry.client.fallen;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.input.*;
import arc.math.*;
import arc.math.geom.*;
import arc.scene.*;
import arc.scene.event.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

import static mindustry.Vars.*;
import static mindustry.client.fallen.DefenseReplay.*;

/** Playback reads a frozen clip while the rolling recorder continues independently. */
final class ReplayDialog extends BaseDialog{
    private static final Color friend = Color.valueOf("6ac9ff"), enemy = Color.valueOf("ff686d"),
        ready = Color.valueOf("6ce4b5"), low = Color.valueOf("ffac51"), down = Color.valueOf("ca9bff");
    private Frame[] clip;
    private final IntIntMap nextUnits = new IntIntMap();
    private final Slider slider = new Slider(0f, 20f, 0.01f, false){
        @Override public void draw(){
            super.draw();
            if(clip == null || length <= 0f) return;
            float inset = getKnobDrawable() == null ? 0f : getKnobDrawable().getMinWidth() / 2f;
            for(int i = 0; i < clip.length; i++){
                if(clip[i].hits.isEmpty()) continue;
                boolean loss = clip[i].hits.contains(Hit::destroyed);
                float px = x + inset + offset(i) / length * (width - 2f * inset);
                Draw.color(loss ? enemy : Pal.accent, parentAlpha);
                Fill.crect(px - 1.5f, y + 3f, 3f, loss ? 12f : 6f);
            }
            Draw.reset();
        }
    };
    private final ReplayMap map = new ReplayMap();
    private final Table body, report = new Table();
    private BreachReview.Incident[] incidents;
    private BreachReview analysis;
    private int selected;
    private final TextButton playButton;
    private final Label time, detail;
    private float cursor, length;
    private int index, lastAttack;
    private boolean playing, limited;
    private TextureRegion terrain;

    ReplayDialog(){
        super("@client.replay.title");
        shouldPause = false;
        cont.defaults().pad(4);
        detail = cont.add("").color(Pal.accent).growX().center().get();
        detail.setAlignment(Align.center);
        cont.row();
        body = cont.table().grow().get();
        cont.row();
        cont.add("@client.replay.legend").wrap().growX().center().get().setAlignment(Align.center);
        cont.row();

        Table bar = cont.table().growX().get();
        bar.defaults().height(44f).pad(2);
        bar.button(Icon.left, Styles.cleari, () -> skip(-1)).width(42f).tooltip("@client.replay.previous");
        playButton = bar.button("@client.replay.pause", Styles.flatt, () -> setPlaying(!playing)).width(118f).get();
        bar.button(Icon.right, Styles.cleari, () -> skip(1)).width(42f).tooltip("@client.replay.next");
        bar.add(slider).growX().padLeft(8);
        time = bar.add("").width(120f).right().get();
        slider.changed(() -> {
            if(clip != null){
                setPlaying(false);
                seek(slider.getValue());
            }
        });

        addCloseButton(140f);
        buttons.button("@client.replay.full", Icon.map, () -> map.focused = false).width(180f);
        buttons.button("@client.replay.breach", Icon.warning, () -> {
            if(clip == null || lastAttack < 0) return;
            focusHit(lastAttack);
            seek(Math.max(0f, offset(lastAttack) - 3f));
            setPlaying(true);
        }).width(200f).disabled(b -> lastAttack < 0);
        hidden(() -> {
            clip = null;
            incidents = null;
            analysis = null;
            report.clearChildren();
            nextUnits.clear();
            if(terrain != null) terrain.texture.dispose();
            terrain = null;
        });
    }

    void play(Frame[] frames){
        setup(false);
        load(frames);
        show();
    }

    void review(BreachReview.Incident[] episodes){
        incidents = episodes;
        setup(true);
        selectEpisode(0);
        show();
    }

    private void setup(boolean review){
        title.setText(Core.bundle.get(review ? "client.breach.title" : "client.replay.title"));
        terrain = new TextureRegion(makeTerrain());
        body.clearChildren();
        body.add(map).grow();
        if(!review) return;
        Table side = body.table(Tex.pane).width(340f).growY().padLeft(6f).get();
        Table header = side.table().growX().get();
        header.button(Icon.left, Styles.cleari, () -> selectEpisode(selected - 1)).size(42f)
            .disabled(b -> selected == 0);
        header.label(() -> incidents == null ? "" : Core.bundle.format("client.breach.episode", selected + 1, incidents.length))
            .growX().labelAlign(Align.center).color(Pal.accent);
        header.button(Icon.right, Styles.cleari, () -> selectEpisode(selected + 1)).size(42f)
            .disabled(b -> incidents == null || selected + 1 >= incidents.length);
        side.row();
        side.pane(report).grow().scrollX(false);
    }

    private void selectEpisode(int number){
        if(incidents == null || number < 0 || number >= incidents.length) return;
        selected = number;
        var incident = incidents[number];
        analysis = new BreachReview(incident);
        load(incident.clip());
        var hit = incident.loss();
        report.clearChildren();
        report.top().left().margin(9f);
        report.defaults().growX().left().padBottom(8f);
        if(incident.wave() > 0) line("client.breach.wave", Color.lightGray, incident.wave());
        line("client.breach.loss", enemy, hit.block().localizedName, Point2.x(hit.pos()), Point2.y(hit.pos()), incident.count());
        if(analysis.partial) line("client.replay.limit", Pal.accent);
        if(analysis.insufficient){
            line("client.breach.short", Color.lightGray);
            return;
        }
        if(analysis.nearest != null){
            line("client.breach.enemy", Color.white, analysis.nearest.localizedName);
            if(analysis.gapSeconds > 0f){
                line("client.breach.gap", low, Strings.fixed(analysis.gapSeconds, 1));
            }else if(analysis.path.size > 1 && !analysis.partial){
                line("client.breach.nogap", ready);
            }
        }else{
            line("client.breach.unseen", Color.lightGray);
        }
        line("client.breach.cover", Pal.accent, analysis.covering);
        issues("client.breach.empty", analysis.dry, low);
        issues("client.breach.power", analysis.blackouts, down);
        issues("client.breach.off", analysis.disabled, Color.lightGray);
        if(!analysis.blackouts.isEmpty() || !analysis.dry.isEmpty()){
            String issue = analysis.blackouts.isEmpty() ? "ammo" : analysis.dry.isEmpty() ? "energy" : "both";
            line("client.breach." + issue, Pal.accent);
        }else if(!analysis.disabled.isEmpty()){
            line("client.breach.enable", Pal.accent);
        }else if(analysis.nearest != null && !analysis.partial){
            line(analysis.covering == 0 ? "client.breach.range" : "client.breach.holding", Color.white);
        }
        line("client.breach.estimate", Color.lightGray);
    }

    private void issues(String key, IntSeq positions, Color color){
        if(positions.isEmpty()) return;
        StringBuilder coords = new StringBuilder();
        for(int i = 0; i < Math.min(positions.size, 4); i++){
            int p = positions.get(i);
            if(i > 0) coords.append("  ");
            coords.append('(').append(Point2.x(p)).append(", ").append(Point2.y(p)).append(')');
        }
        if(positions.size > 4) coords.append(" …");
        line(key, color, positions.size, coords);
    }

    private void line(String key, Color color, Object... args){
        report.add(Core.bundle.format(key, args)).color(color).wrap().fontScale(0.9f).row();
    }

    private void load(Frame[] frames){
        index = -1;
        clip = frames;
        length = offset(clip.length - 1);
        lastAttack = -1;
        limited = false;
        for(int i = 0; i < clip.length; i++){
            limited |= clip[i].limited;
            if(clip[i].hits.any() && (lastAttack < 0 || !clip[lastAttack].hits.contains(h -> h.destroyed())
                || clip[i].hits.contains(h -> h.destroyed()))) lastAttack = i;
        }
        slider.setRange(0f, Math.max(0.01f, length));
        map.focused = false;
        if(lastAttack >= 0) focusHit(lastAttack);
        index = -1;
        seek(0f);
        setPlaying(true);
    }

    /** Only static terrain goes in the background. Live units or newly rebuilt walls must not appear in the past. */
    private Texture makeTerrain(){
        int step = Math.max(1, Mathf.ceil(Math.max(world.width(), world.height()) / 768f));
        int w = (world.width() + step - 1) / step, h = (world.height() + step - 1) / step;
        Pixmap pixels = new Pixmap(w, h);
        try{
            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    var t = world.tile(x * step, y * step);
                    int color = 0x12141aff;
                    if(!state.rules.fog || fogControl.isDiscovered(player.team(), t.x, t.y)){
                        color = (t.block().isStatic() ? t.block() : t.floor()).mapColor.rgba() | 0xff;
                    }
                    pixels.set(x, h - 1 - y, color);
                }
            }
            return new Texture(pixels);
        }finally{
            pixels.dispose();
        }
    }

    private float offset(int i){
        return (float)((clip[i].tick - clip[0].tick) / 60d);
    }

    private void focusHit(int i){
        var hits = clip[i].hits;
        Hit hit = incidents != null && i == clip.length - 1 ? incidents[selected].loss() : hits.find(Hit::destroyed);
        if(hit == null) hit = hits.first();
        map.focus(Point2.x(hit.pos()), Point2.y(hit.pos()));
    }

    private void skip(int direction){
        if(clip == null) return;
        setPlaying(false);
        for(int i = index + direction; i >= 0 && i < clip.length; i += direction){
            if(clip[i].hits.any()){
                focusHit(i);
                seek(offset(i));
                return;
            }
        }
        seek(direction > 0 ? length : 0f);
    }

    private void setPlaying(boolean value){
        playing = value;
        if(playing && cursor >= length) seek(0f);
        playButton.setText(Core.bundle.get(value ? "client.replay.pause" : "client.replay.play"));
    }

    @Override
    public void act(float delta){
        super.act(delta);
        if(clip == null || !playing || slider.isDragging()) return;
        seek(cursor + delta);
        if(cursor >= length) setPlaying(false);
    }

    private void seek(float seconds){
        cursor = Mathf.clamp(seconds, 0f, length);
        slider.setValue(cursor, false);
        time.setText(Strings.fixed(cursor, 1) + " / " + Strings.fixed(length, 1));
        int frame = Math.max(index, 0);
        while(frame > 0 && offset(frame) > cursor) frame--;
        while(frame + 1 < clip.length && offset(frame + 1) <= cursor) frame++;
        if(index == frame) return;
        index = frame;
        nextUnits.clear();
        if(index + 1 < clip.length){
            IntSeq ids = clip[index + 1].units;
            for(int i = 0; i < ids.size; i += 2) nextUnits.put(ids.items[i], i / 2);
        }

        String info = Core.bundle.get("client.replay.hint");
        for(int i = index; i >= 0 && offset(index) - offset(i) < 1.5f; i--){
            if(clip[i].hits.isEmpty()) continue;
            Hit hit = incidents != null && i == clip.length - 1 ? incidents[selected].loss() : clip[i].hits.find(Hit::destroyed);
            if(hit == null) hit = clip[i].hits.first();
            info = Core.bundle.format(hit.destroyed() ? "client.replay.loss" : "client.replay.hit",
                hit.block().localizedName, Point2.x(hit.pos()), Point2.y(hit.pos()));
            break;
        }
        detail.setText(info + (limited ? "  [lightgray]" + Core.bundle.get("client.replay.limit") : ""));
    }

    private final class ReplayMap extends Element{
        float left, bottom, scale, centerX, centerY;
        boolean focused;

        ReplayMap(){
            touchable = Touchable.enabled;
            addListener(new InputListener(){
                @Override public boolean touchDown(InputEvent event, float mx, float my, int pointer, KeyCode button){
                    if(scale <= 0f) return false;
                    if(button == KeyCode.mouseRight) focused = false;
                    else focus((x + mx - left) / scale, (y + my - bottom) / scale);
                    return true;
                }
            });
        }

        void focus(float tx, float ty){
            centerX = tx;
            centerY = ty;
            focused = true;
        }

        @Override public void draw(){
            if(clip == null || terrain == null || index < 0 || width <= 0 || height <= 0 || !clipBegin()) return;
            float w = world.width(), h = world.height();
            scale = Math.min(width / w, height / h);
            if(focused) scale = Math.max(scale, Math.min(width, height) / 72f);
            float dw = w * scale, dh = h * scale;
            left = x + (dw <= width ? (width - dw) / 2f : Mathf.clamp(width / 2f - centerX * scale, width - dw, 0f));
            bottom = y + (dh <= height ? (height - dh) / 2f : Mathf.clamp(height / 2f - centerY * scale, height - dh, 0f));

            Draw.color(Color.black, 0.84f * parentAlpha);
            Fill.crect(x, y, width, height);
            Draw.color(0.48f, 0.51f, 0.57f, parentAlpha);
            Draw.rect(terrain, left + dw / 2f, bottom + dh / 2f, dw, dh);
            drawBuildings(clip[index]);
            if(analysis != null) drawApproach();
            drawUnits(clip[index]);
            for(int i = index; i >= 0 && cursor - offset(i) < 1.2f; i--){
                float age = (cursor - offset(i)) / 1.2f;
                for(Hit hit : clip[i].hits){
                    float px = left + (Point2.x(hit.pos()) + 0.5f + hit.block().offset / tilesize) * scale;
                    float py = bottom + (Point2.y(hit.pos()) + 0.5f + hit.block().offset / tilesize) * scale;
                    Draw.color(hit.destroyed() ? enemy : Pal.accent, parentAlpha * (1f - age));
                    Lines.stroke(hit.destroyed() ? 3f : 1.7f);
                    Lines.circle(px, py, 5f + age * 20f);
                    if(hit.destroyed()){
                        Lines.line(px - 6, py - 6, px + 6, py + 6);
                        Lines.line(px - 6, py + 6, px + 6, py - 6);
                    }
                }
            }
            Draw.reset();
            Lines.stroke(1f);
            clipEnd();
        }

        void drawBuildings(Frame frame){
            var data = frame.buildings;
            for(int i = 0; i < data.size; i += 2){
                int pos = data.items[i], code = data.items[i + 1], status = code >>> 16;
                var block = content.block(code & 0xffff);
                if(block == null) continue;
                float px = left + (Point2.x(pos) + 0.5f + block.offset / tilesize) * scale;
                float py = bottom + (Point2.y(pos) + 0.5f + block.offset / tilesize) * scale;
                float r = Math.max(status == wall ? 0.8f : 2f, block.size * scale * 0.48f);
                if(px < x - r || px > x + width + r || py < y - r || py > y + height + r) continue;
                Draw.color(switch(status){
                    case wall -> Color.lightGray;
                    case core -> Pal.accent;
                    case shield -> friend;
                    case empty -> low;
                    case offline, unpowered -> down;
                    case firing -> Color.white;
                    default -> ready;
                }, parentAlpha);
                Fill.square(px, py, r);
                if(status == core || status == firing){
                    Lines.stroke(1.5f);
                    Lines.square(px, py, r + 2.5f);
                }
                if(status != wall && r >= 6f){
                    Draw.color(Color.white, parentAlpha * 0.65f);
                    Draw.rect(block.uiIcon, px, py, r * 1.6f, r * 1.6f);
                }
            }
        }

        void drawApproach(){
            var path = analysis.path;
            Lines.stroke(3f);
            for(int i = 1; i < path.size; i++){
                var a = path.get(i - 1);
                var b = path.get(i);
                Draw.color(!a.covered() && !b.covered() ? low : ready, parentAlpha * 0.9f);
                Lines.line(left + (a.x()/tilesize + 0.5f)*scale, bottom + (a.y()/tilesize + 0.5f)*scale,
                    left + (b.x()/tilesize + 0.5f)*scale, bottom + (b.y()/tilesize + 0.5f)*scale);
            }
            Hit loss = incidents[selected].loss();
            Draw.color(enemy, parentAlpha);
            Lines.stroke(2f);
            Lines.circle(left + (Point2.x(loss.pos()) + 0.5f + loss.block().offset / tilesize) * scale,
                bottom + (Point2.y(loss.pos()) + 0.5f + loss.block().offset / tilesize) * scale, 11f);
        }

        void drawUnits(Frame frame){
            Frame next = index + 1 < clip.length ? clip[index + 1] : null;
            float alpha = next == null ? 0f : Mathf.clamp((cursor - offset(index)) / Math.max(0.001f, offset(index + 1) - offset(index)));
            var coords = frame.positions.items;
            for(int i = 0, k = 0; i < frame.units.size; i += 2, k += 3){
                int id = frame.units.items[i], type = frame.units.items[i + 1];
                float tx = coords[k], ty = coords[k + 1];
                int n = nextUnits.get(id, -1);
                if(next != null && n >= 0 && next.units.items[n * 2 + 1] == type){
                    tx = Mathf.lerp(tx, next.positions.items[n * 3], alpha);
                    ty = Mathf.lerp(ty, next.positions.items[n * 3 + 1], alpha);
                }
                float px = left + (tx / tilesize + 0.5f) * scale, py = bottom + (ty / tilesize + 0.5f) * scale;
                if(px < x - 16 || px > x + width + 16 || py < y - 16 || py > y + height + 16) continue;
                var unit = content.unit(type < 0 ? ~type : type);
                if(unit == null) continue;
                Color color = type < 0 ? enemy : friend;
                float side = Mathf.clamp(unit.hitSize / tilesize * scale, 4f, 28f);
                Draw.color(color, parentAlpha);
                if(side < 8f) Fill.circle(px, py, side * 0.52f);
                else{
                    Draw.color(Color.white, parentAlpha);
                    Draw.mixcol(color, 0.87f);
                    Draw.rect(unit.uiIcon, px, py, side, side, coords[k + 2] - 90f);
                    Draw.mixcol();
                }
            }
        }
    }
}
