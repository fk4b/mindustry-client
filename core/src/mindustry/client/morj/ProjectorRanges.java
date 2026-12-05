package mindustry.client.morj;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.blocks.defense.*;

import static mindustry.Vars.*;

/**
 * Filled ranges for the player's overdrive, mend, regen and force projectors.
 * Same shapes as MI2: a tinted disk, a pulsing mend polygon, a regen square, a shield polygon.
 */
public final class ProjectorRanges{
    private static final Seq<OverdriveProjector.OverdriveBuild> overdrives = new Seq<>();
    private static final Blending erase = new Blending(Gl.zero, Gl.zero);
    private static final Blending composite = new Blending(Gl.one, Gl.oneMinusSrcAlpha);
    private static FrameBuffer overdriveRanges;

    private ProjectorRanges(){}

    public static boolean enabled(){
        return Core.settings.getBool("projectors", false);
    }

    public static void draw(){
        if(!enabled() || state.isMenu() || player == null) return;
        Team team = player.team();
        Rect cam = Core.camera.bounds(Tmp.r1);
        overdrives.clear();
        Groups.build.each(build -> {
            if(build == null || !build.isValid() || build.team != team) return;
            if(state.rules.fog && !build.isDiscovered(team)) return;
            if(build instanceof OverdriveProjector.OverdriveBuild over){
                float range = over.realRange();
                if(range > 1f && seen(cam, over.x, over.y, range + 1f)){
                    overdrives.add(over);
                }
            }else if(build instanceof MendProjector.MendBuild mend){
                drawMend(mend, cam);
            }else if(build instanceof RegenProjector.RegenProjectorBuild regen){
                drawRegen(regen, cam);
            }else if(build instanceof ForceProjector.ForceBuild force){
                drawForce(force, cam);
            }
        });
        drawOverdrives();
        Draw.reset();
    }

    private static float overdriveStrength(OverdriveProjector.OverdriveBuild build){
        return build.efficiency > 0.01f ? build.realBoost() : 0f;
    }

    private static void drawOverdrives(){
        if(overdrives.isEmpty()) return;
        overdrives.sort(ProjectorRanges::overdriveStrength);
        if(overdriveStrength(overdrives.first()) == overdriveStrength(overdrives.peek())){
            overdrives.each(ProjectorRanges::drawOverdrive);
        }else{
            Draw.draw(Draw.z(), ProjectorRanges::drawClippedOverdrives);
        }
    }

    private static void drawClippedOverdrives(){
        if(overdriveRanges == null) overdriveRanges = new FrameBuffer();
        overdriveRanges.resize(Core.graphics.getBackBufferWidth(), Core.graphics.getBackBufferHeight());
        overdriveRanges.begin(Color.clear);
        Draw.blend();
        Draw.reset();

        for(int start = 0; start < overdrives.size; ){
            float strength = overdriveStrength(overdrives.get(start));
            int end = start + 1;
            while(end < overdrives.size && overdriveStrength(overdrives.get(end)) == strength) end++;

            if(start > 0){
                // Cut through all weaker ranges before painting any circles of this strength.
                Draw.blend(erase);
                for(int i = start; i < end; i++){
                    var build = overdrives.get(i);
                    float radius = build.realRange();
                    Fill.poly(build.x, build.y, circleSides(radius), radius + 1f);
                }
                Draw.flush();
                Draw.blend();
            }

            for(int i = start; i < end; i++){
                drawOverdrive(overdrives.get(i));
            }
            Draw.flush();
            start = end;
        }

        overdriveRanges.end();
        // Normal blending in the buffer has already multiplied RGB by alpha.
        composite.apply();
        overdriveRanges.blit(Shaders.screenspace);
        Blending.normal.apply();
    }

    private static int circleSides(float radius){
        return Math.max(24, (int)radius / 4);
    }

    private static void drawOverdrive(OverdriveProjector.OverdriveBuild build){
        OverdriveProjector block = (OverdriveProjector)build.block;
        float range = build.realRange();
        int sides = circleSides(range);
        boolean live = build.efficiency > 0.01f;

        if(live){
            Draw.color(block.baseColor, block.phaseColor, build.phaseHeat);
        }else{
            Draw.color(Color.black);
        }
        Draw.alpha(0.12f);
        Fill.poly(build.x, build.y, sides, range);
        if(Core.settings.getBool("animatedshields", true)){
            drawOverdriveDiamonds(build.x, build.y, range, sides, live);
        }
        Lines.stroke(2f);
        Draw.alpha(live ? 0.95f : 0.4f);
        Lines.poly(build.x, build.y, sides, range);
        Draw.reset();
    }

    private static void drawOverdriveDiamonds(float x, float y, float range, int sides, boolean live){
        float halfWidth = 3.5f, halfHeight = 2.4f;
        float innerRadius = range * Mathf.cos(Mathf.pi / sides) - halfWidth;
        if(innerRadius <= 0f) return;

        // Anchor the staggered pattern to world coordinates so it drifts without following the camera.
        float spacing = Math.max(32f, range / 10f);
        float rowSpacing = spacing * 0.75f;
        float drift = Time.time % 210f / 210f;
        float offsetX = drift * spacing, offsetY = drift * rowSpacing * 2f;
        float pulse = 0.6f + Mathf.sin(Time.time, 75f, 0.4f);
        Draw.alpha(pulse * (live ? 0.46f : 0.32f));

        int firstRow = Mathf.ceil((y - innerRadius - offsetY) / rowSpacing);
        int lastRow = Mathf.floor((y + innerRadius - offsetY) / rowSpacing);
        for(int row = firstRow; row <= lastRow; row++){
            float cy = row * rowSpacing + offsetY;
            float dy = cy - y;
            float halfSpan = Mathf.sqrt(Math.max(0f, innerRadius * innerRadius - dy * dy));
            float stagger = offsetX + (row & 1) * spacing * 0.5f;
            int firstColumn = Mathf.ceil((x - halfSpan - stagger) / spacing);
            int lastColumn = Mathf.floor((x + halfSpan - stagger) / spacing);
            for(int column = firstColumn; column <= lastColumn; column++){
                float cx = column * spacing + stagger;
                Fill.quad(cx - halfWidth, cy, cx, cy - halfHeight, cx + halfWidth, cy, cx, cy + halfHeight);
            }
        }
    }

    private static void drawMend(MendProjector.MendBuild build, Rect cam){
        if(build.efficiency <= 0f) return;
        MendProjector block = (MendProjector)build.block;
        float range = block.range + build.phaseHeat * block.phaseRangeBoost;
        if(range <= 1f || !seen(cam, build.x, build.y, range)) return;
        float pulse = Mathf.pow(1f - Mathf.clamp(build.charge / block.reload), 5f);

        Draw.color(block.baseColor);
        Draw.alpha(0.05f * Math.max(pulse, 0.35f));
        Fill.poly(build.x, build.y, 18, range);
        Lines.stroke(1.6f);
        Draw.color(block.baseColor);
        Draw.alpha(pulse > 0.1f ? 0.35f + pulse * 0.65f : 0.3f);
        Lines.poly(build.x, build.y, 18, range);
        Draw.reset();
    }

    private static void drawRegen(RegenProjector.RegenProjectorBuild build, Rect cam){
        RegenProjector block = (RegenProjector)build.block;
        float size = block.range * tilesize;
        if(size <= 1f || !seen(cam, build.x, build.y, size / 2f)) return;
        boolean live = build.efficiency > 0.01f;

        Draw.color(block.baseColor);
        Draw.alpha(live ? 0.12f : 0.05f);
        Fill.rect(build.x, build.y, size, size);
        Lines.stroke(2f);
        Draw.alpha(live ? 0.95f : 0.4f);
        Lines.rect(build.x - size / 2f, build.y - size / 2f, size, size);
        Draw.reset();
    }

    private static void drawForce(ForceProjector.ForceBuild build, Rect cam){
        ForceProjector block = (ForceProjector)build.block;
        float range = build.realRadius();
        if(range <= 1f || !seen(cam, build.x, build.y, range)) return;
        boolean live = build.efficiency > 0.01f && !build.broken;

        Draw.color(build.team.color);
        Draw.alpha(live ? 0.1f : 0.04f);
        Fill.poly(build.x, build.y, block.sides, range, block.shieldRotation);
        if(!renderer.hideShieldOutline){
            Lines.stroke(live ? 2f : 1f);
            Draw.alpha(live ? 0.9f : 0.35f);
            Lines.poly(build.x, build.y, block.sides, range, block.shieldRotation);
        }
        Draw.reset();
    }

    private static boolean seen(Rect cam, float x, float y, float range){
        return cam.overlaps(x - range, y - range, range * 2f, range * 2f);
    }
}
