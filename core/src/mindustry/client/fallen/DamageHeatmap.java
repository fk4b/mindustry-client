package mindustry.client.fallen;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.ui.*;

import static mindustry.Vars.*;

/** Damage reported locally for friendly buildings. History survives repairs and tile removal. */
public final class DamageHeatmap{
    static final int maxCells = 4096, waveCount = 3, timeBuckets = 60, bucketTicks = 3 * 60;
    private static final History history = new History();
    private static final Rect view = new Rect();
    private static final Color warm = Color.valueOf("ffdf62"), hot = Color.valueOf("ff852c"),
        peak = Color.valueOf("ff314c"), tint = new Color(), oldColor = new Color();
    private static final GlyphLayout layout = new GlyphLayout();
    private static boolean initialized;

    private DamageHeatmap(){}

    static final class Cell{
        final float[] amounts;
        final int[] losses;
        float x, y, radius, damage;
        int destroyed;

        Cell(int count){
            amounts = new float[count];
            losses = new int[count];
        }

        // Recompute only on a wave/bucket change. This avoids accumulating rounding residue.
        void expire(int from, int to){
            for(int i = from; i < to; i++){
                int slot = (i + 1) % amounts.length;
                amounts[slot] = 0f;
                losses[slot] = 0;
            }
            damage = 0f;
            destroyed = 0;
            for(int i = 0; i < amounts.length; i++){
                damage += amounts[i];
                destroyed += losses[i];
            }
        }
    }

    /** Fixed ring per damaged location, independent of fire rate and number of repairs. */
    static final class History{
        final IntMap<Cell> cells = new IntMap<>();
        Team team;
        boolean waves;
        int period;
        float maximum;
        double tick;

        void clear(){
            cells.clear();
            team = null;
            maximum = 0f;
        }

        void advance(Team owner, boolean useWaves, int wave, double now){
            int next = useWaves ? Math.max(0, wave) : (int)(now / bucketTicks);
            int length = useWaves ? waveCount : timeBuckets;
            if(owner != team || useWaves != waves || now < tick || next < period || next - period >= length){
                clear();
                team = owner;
                waves = useWaves;
            }else if(period != next){
                maximum = 0f;
                var iter = cells.entries();
                while(iter.hasNext()){
                    Cell cell = iter.next().value;
                    cell.expire(period, next);
                    if(cell.damage == 0f && cell.destroyed == 0) iter.remove();
                    else maximum = Math.max(maximum, cell.damage);
                }
            }
            period = next;
            tick = now;
        }

        void record(int pos, float x, float y, float radius, float amount, boolean destroyed){
            if(!destroyed && (!(amount > 0) || !Float.isFinite(amount))) return;
            Cell cell = cells.get(pos);
            if(cell == null){
                if(cells.size >= maxCells) return;
                cells.put(pos, cell = new Cell(waves ? waveCount : timeBuckets));
            }
            cell.x = x;
            cell.y = y;
            cell.radius = radius;
            int slot = period % cell.amounts.length;
            if(destroyed){
                cell.losses[slot]++;
                cell.destroyed++;
            }else if(Float.isFinite(cell.damage + amount)){
                cell.amounts[slot] += amount;
                cell.damage += amount;
                maximum = Math.max(maximum, cell.damage);
            }
        }
    }

    public static boolean enabled(){
        return Core.settings.getBool("damageheatmap", false);
    }

    public static void toggle(){
        Core.settings.put("damageheatmap", !enabled());
        if(enabled() && history.cells.isEmpty()) ui.showInfoFade(Core.bundle.get("client.heat.empty"));
    }

    public static void init(){
        if(initialized) return;
        initialized = true;
        Events.on(ResetEvent.class, event -> history.clear());
        Events.on(WorldLoadEvent.class, event -> history.clear());
        Events.run(Trigger.update, DamageHeatmap::update);
        Events.on(WaveEvent.class, event -> update());
        Events.on(BlockDestroyEvent.class, event -> record(event.tile.build, 0f, true));
    }

    private static void update(){
        if(player == null || !state.isGame() || !(enabled() || Core.settings.getBool("defensereplay", true))){
            if(history.team != null) history.clear();
            return;
        }
        history.advance(player.team(), state.rules.waves, state.wave, state.tick);
    }

    /** From DamageNumbers before its camera/player filters. Includes splash and shield absorption. */
    public static void hit(Building build, float amount){
        if(build == null || !(amount > 0f) || !Float.isFinite(amount)) return;
        // The local health value already includes this hit in single player. Exclude lethal overkill.
        if(build.health < 0f) amount += build.health;
        record(build, amount, false);
    }

    private static void record(Building build, float amount, boolean destroyed){
        if(build == null || build.tile == null || build.block == null || history.team == null || build.team != history.team
            || player == null || player.team() != history.team || build.tile.build != build) return;
        history.record(build.pos(), build.x, build.y, build.block.size * tilesize / 2f, amount, destroyed);
    }

    public static void draw(){
        if(!enabled() || history.cells.isEmpty() || player == null || player.team() != history.team || !state.isGame() || !ui.hudfrag.shown) return;
        Core.camera.bounds(view);
        float px = 1f / Math.max(0.01f, renderer.camerascale);
        boolean hover = !Core.scene.hasMouse() && !Core.scene.hasDialog();
        float mx = Core.input.mouseWorldX(), my = Core.input.mouseWorldY();
        Cell selected = null;
        float closest = Float.MAX_VALUE;
        float oldZ = Draw.z(), oldStroke = Lines.getStroke();
        Draw.z(Layer.overlayUI - 0.1f);
        try{
            TextureRegion glow = Core.atlas.find("circle-shadow");
            for(Cell cell : history.cells.values()){
                float x = cell.x, y = cell.y;
                float r = Math.max(cell.radius, px * 2f);
                if(!view.overlaps(x - 3f * r, y - 3f * r, 6f * r, 6f * r)) continue;
                float weight = history.maximum > 0 ? Mathf.sqrt(Mathf.clamp(cell.damage / history.maximum)) : 0f;
                if(weight <= 0.5f) tint.set(warm).lerp(hot, weight * 2f);
                else tint.set(hot).lerp(peak, weight * 2f - 1f);
                if(cell.damage > 0){
                    Draw.color(tint, 0.21f + 0.37f * weight);
                    Draw.rect(glow, x, y, 5f * r, 5f * r);
                    Draw.color(tint, 0.19f + 0.37f * weight);
                    Fill.square(x, y, 0.95f * r);
                    Draw.color(tint, 0.95f);
                    Lines.stroke(Math.min(1.5f * px, r / 3f));
                    Lines.square(x, y, 0.90f * r);
                }
                if(cell.destroyed > 0){
                    float size = Math.min(7f * px, r * 0.6f);
                    Lines.stroke(Math.min(3.5f * px, r * 0.72f), Pal.darkestGray);
                    cross(x, y, size);
                    Lines.stroke(Math.min(1.8f * px, r * 0.4f), Color.white);
                    cross(x, y, size);
                }
                if(hover && Math.abs(x - mx) <= r && Math.abs(y - my) <= r){
                    float dst = Mathf.dst2(x, y, mx, my);
                    if(dst < closest){
                        closest = dst;
                        selected = cell;
                    }
                }
            }
            if(selected != null && Fonts.outline != null) tooltip(selected, px);
        }finally{
            Draw.reset();
            Draw.z(oldZ);
            Lines.stroke(oldStroke);
        }
    }

    private static void cross(float x, float y, float r){
        Lines.line(x - r, y - r, x + r, y + r, false);
        Lines.line(x - r, y + r, x + r, y - r, false);
    }

    private static void tooltip(Cell cell, float px){
        String span = Core.bundle.get(history.waves ? "client.heat.waves" : "client.heat.time");
        String info = cell.damage > 0f
            ? Core.bundle.format("client.heat.detail", Strings.autoFixed(cell.damage, 1), cell.destroyed, span)
            : Core.bundle.format("client.heat.lost", cell.destroyed, span);
        Font font = Fonts.outline;
        boolean integers = font.usesIntegerPositions();
        float sx = font.getData().scaleX, sy = font.getData().scaleY;
        oldColor.set(font.getColor());
        try{
            font.setUseIntegerPositions(false);
            font.getData().setScale(sy * 12f * px / Math.max(font.getCapHeight(), 1f));
            font.setColor(Color.white);
            layout.setText(font, info);
            float margin = layout.width / 2f + 6f * px;
            float x = Mathf.clamp(cell.x, view.x + margin, view.x + view.width - margin);
            float dy = cell.radius + 16f * px;
            float y = cell.y - dy < view.y + 12f * px ? cell.y + dy : cell.y - dy;
            Draw.z(Layer.overlayUI + 0.9f);
            Draw.color(Pal.darkestGray, 0.92f);
            Fill.rect(x, y, margin * 2f, layout.height + 8f * px);
            Draw.color();
            font.draw(layout, x - layout.width / 2f, y + layout.height / 2f);
        }finally{
            font.getData().setScale(sx, sy);
            font.setUseIntegerPositions(integers);
            font.setColor(oldColor);
        }
    }
}
