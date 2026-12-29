package mindustry.client.fallen;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.util.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.BaseTurret.BaseTurretBuild;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import mindustry.world.consumers.*;
import mindustry.world.meta.BlockFlag;

import static mindustry.Vars.*;

/** Local estimate of sustained firing time at the current speed, with no resupply. */
public final class TurretReadiness{
    private static final GlyphLayout layout = new GlyphLayout();
    private static final StringBuilder text = new StringBuilder();
    private static final Rect view = new Rect();
    private static final Color oldColor = new Color();

    private TurretReadiness(){}

    public enum Status{ reserve, empty, power, nopower, noheat, noliquid, disabled, starting, ready, unknown }

    public record Estimate(Status status, float seconds){
        Estimate(Status status){
            this(status, 0f);
        }
    }

    /** Test the magazine alone. TurretBuild.hasAmmo() can reorder stacks or fail due to power. */
    public static boolean empty(TurretBuild build){
        if(build instanceof ItemTurret.ItemTurretBuild){
            int cost = Math.max(1, ((Turret)build.block).ammoPerShot);
            for(int i = 0; i < build.ammo.size; i++){
                var entry = build.ammo.get(i);
                if((entry.amount >= cost || build.cheating()) && entry.type() != null) return false;
            }
            return true;
        }
        if(build instanceof LiquidTurret.LiquidTurretBuild || build instanceof ContinuousLiquidTurret.ContinuousLiquidTurretBuild){
            return build.liquids == null || !build.hasAmmo();
        }
        if(build instanceof PayloadAmmoTurret.PayloadTurretBuild payload) return payload.peekAmmo() == null;
        return false;
    }

    public static Estimate estimate(BaseTurretBuild build){
        if(!build.enabled || build.timeScale() <= 0f) return new Estimate(Status.disabled);
        if(build.activationTimer > 0) return new Estimate(Status.starting);
        if(build instanceof TurretBuild turret && empty(turret)) return new Estimate(Status.empty);
        if(build.cheating()) return new Estimate(Status.ready);

        boolean powered = build.block.consPower != null;
        float speed = build.timeScale();
        if(powered){
            if(build.power == null || !(build.power.status > 0)) return new Estimate(Status.nopower);
            speed *= Mathf.clamp(build.power.status);
        }
        if(build.block instanceof Turret turret && build instanceof TurretBuild gun && turret.heatRequirement > 0){
            if(!(gun.heatReq > 0)) return new Estimate(Status.noheat);
            speed *= Math.min(gun.heatReq / turret.heatRequirement, turret.maxHeatEfficiency);
        }

        // Required side inputs (e.g. nitrogen for Lustre) also limit sustained fire.
        float ticks = Float.POSITIVE_INFINITY;
        for(Consume consume : build.block.nonOptionalConsumers){
            if(consume instanceof ConsumeLiquid input && input.amount > 0f){
                if(build.liquids == null || build.liquids.get(input.liquid) <= 0) return new Estimate(Status.noliquid);
                float rate = input.amount * input.multiplier.get(build);
                if(rate > 0) ticks = Math.min(ticks, build.liquids.get(input.liquid) / (rate * speed));
            }
        }
        if(build instanceof LaserTurret.LaserTurretBuild laser && build.block instanceof LaserTurret block
            && block.coolant != null && laser.reloadCounter > 0 && laser.bullets.isEmpty()
            && (laser.liquids == null || laser.liquids.currentAmount() <= 0)) return new Estimate(Status.noliquid);

        if(build instanceof ContinuousLiquidTurret.ContinuousLiquidTurretBuild beam){
            var turret = (ContinuousLiquidTurret)build.block;
            if(turret.liquidConsumed <= 0f) return new Estimate(Status.ready);
            ticks = Math.min(ticks, beam.liquids.currentAmount() * beam.peekAmmo().ammoMultiplier / (turret.liquidConsumed * speed));
        }else if(build instanceof ItemTurret.ItemTurretBuild || build instanceof LiquidTurret.LiquidTurretBuild
            || build instanceof PayloadAmmoTurret.PayloadTurretBuild){
            ticks = Math.min(ticks, magazineTicks((TurretBuild)build, speed));
        }else if(ticks == Float.POSITIVE_INFINITY){
            return new Estimate(powered ? Status.power : Status.ready);
        }
        return ticks > 0 && Float.isFinite(ticks) ? new Estimate(Status.reserve, ticks / 60f) : new Estimate(Status.unknown);
    }

    private static float magazineTicks(TurretBuild build, float speed){
        Turret turret = (Turret)build.block;
        float ticks = 0;
        if(build instanceof ItemTurret.ItemTurretBuild){
            // Ammo entries already include ammoMultiplier. Incomplete stacks never combine.
            int cost = Math.max(1, turret.ammoPerShot);
            for(int i = 0; i < build.ammo.size; i++){
                var entry = build.ammo.get(i);
                ticks += firingTicks(turret, entry.type(), entry.amount / cost);
            }
        }else if(build instanceof LiquidTurret.LiquidTurretBuild){
            BulletType ammo = build.peekAmmo();
            ticks = firingTicks(turret, ammo, (int)(build.liquids.currentAmount() * ammo.ammoMultiplier));
        }else if(build instanceof PayloadAmmoTurret.PayloadTurretBuild payload){
            for(var entry : ((PayloadAmmoTurret)turret).ammoTypes){
                ticks += firingTicks(turret, entry.value, payload.payloads.get(entry.key));
            }
        }

        // A tank of coolant only boosts reload until it runs out.
        if(turret.coolant != null && build.liquids != null){
            Liquid coolant = turret.coolant instanceof ConsumeLiquidFilter filter ? filter.getConsumed(build) :
                turret.coolant instanceof ConsumeLiquid single ? single.liquid : null;
            if(coolant != null){
                float gain = coolant.heatCapacity * turret.coolantMultiplier;
                float boosted = ticks / (1f + turret.coolant.amount * gain);
                ticks -= Math.min(turret.coolant.amount * boosted, build.liquids.get(coolant)) * gain;
            }
        }
        return ticks / speed;
    }

    private static float firingTicks(Turret turret, BulletType ammo, int uses){
        if(uses <= 0 || ammo == null) return 0f;
        var pattern = ammo.shootPattern == null ? turret.shoot : ammo.shootPattern;
        float cycles = turret.consumeAmmoOnce ? uses : (float)uses / Math.max(1, pattern.shots);
        float reload = turret.reload / ammo.reloadMultiplier;
        return cycles * (turret.reloadWhileCharging ? Math.max(reload, pattern.firstShotDelay) : reload + pattern.firstShotDelay);
    }

    public static void draw(){
        if(!Core.settings.getBool("turretreadiness", false) || !state.isGame() || player == null || !ui.hudfrag.shown) return;
        var turrets = indexer.getFlagged(player.team(), BlockFlag.turret);
        Font font = Fonts.outline;
        if(turrets == null || turrets.isEmpty() || font == null) return;
        Core.camera.bounds(view);
        float zoom = Math.max(0.01f, renderer.camerascale);
        float pixel = 1f / zoom;
        Building hover = Core.scene.hasMouse() || Core.scene.hasDialog() ? null : world.buildWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        float oldZ = Draw.z(), oldX = font.getData().scaleX, oldY = font.getData().scaleY;
        oldColor.set(font.getColor());
        boolean integers = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        font.getData().setScale(oldY * 11f * pixel / Math.max(font.getCapHeight(), 1f));
        Draw.z(Layer.overlayUI);
        try{
            for(int i = 0; i < turrets.size; i++){
                if(!(turrets.get(i) instanceof BaseTurretBuild build) || build.team != player.team()
                    || !view.contains(build.x, build.y) || !build.isValid()) continue;
                Estimate reading = estimate(build);
                float diameter = build.block.size * tilesize;
                Color color = color(build, reading);
                if(diameter * zoom >= 25f){
                    font.setColor(color);
                    layout.setText(font, compact(build, reading));
                    if(layout.width + 4f * pixel <= diameter){
                        label(font, build.x, build.y - diameter * 0.21f, pixel);
                        continue;
                    }
                }
                // At a distance switch to dots so labels in a row of turrets never overlap.
                float radius = Math.min(diameter * 0.3f, 4f * pixel);
                Draw.color(Pal.darkestGray);
                Fill.circle(build.x, build.y, radius);
                Draw.color(color);
                Fill.circle(build.x, build.y, radius * 0.73f);
            }
            if(hover instanceof BaseTurretBuild build && build.team == player.team() && build.isValid()){
                Estimate reading = estimate(build);
                font.setColor(color(build, reading));
                layout.setText(font, detail(build, reading));
                float margin = layout.width / 2f + 4f * pixel;
                float x = Mathf.clamp(build.x, view.x + margin, view.x + view.width - margin);
                float dy = build.block.size * tilesize / 2f + 14f * pixel;
                float y = build.y + dy + 10f * pixel > view.y + view.height ? build.y - dy : build.y + dy;
                label(font, x, y, pixel);
            }
        }finally{
            font.getData().setScale(oldX, oldY);
            font.setUseIntegerPositions(integers);
            font.setColor(oldColor);
            Draw.reset();
            Draw.z(oldZ);
        }
    }

    private static void label(Font font, float x, float y, float pixel){
        Draw.color(Pal.darkestGray, 0.85f);
        Fill.rect(x, y, layout.width + 4f * pixel, layout.height + 5f * pixel);
        Draw.color();
        font.draw(layout, x - layout.width / 2f, y + layout.height / 2f);
    }

    private static Color color(BaseTurretBuild build, Estimate reading){
        return switch(reading.status){
            case reserve -> reading.seconds < 3f ? Pal.accent : Pal.heal;
            case power -> build.power.status < 0.95f ? Pal.accent : Color.sky;
            case ready -> Pal.heal;
            case starting, unknown -> Color.lightGray;
            default -> Pal.remove;
        };
    }

    private static CharSequence compact(BaseTurretBuild build, Estimate reading){
        text.setLength(0);
        return switch(reading.status){
            case reserve -> text.append(reading.seconds < 1f ? "<1" : Math.round(reading.seconds)).append(Core.bundle.get("client.readiness.seconds"));
            case power -> text.append(Iconc.power).append(Math.round(build.power.status * 100f)).append('%');
            case empty -> "0";
            case disabled -> text.append(Iconc.pause);
            case noheat -> text.append(Iconc.waves);
            case noliquid -> text.append(Iconc.liquid);
            case nopower -> text.append(Iconc.power);
            case ready -> text.append(Iconc.ok);
            case starting -> "...";
            case unknown -> "?";
        };
    }

    private static String detail(BaseTurretBuild build, Estimate reading){
        String key = "client.readiness." + reading.status;
        return switch(reading.status){
            case reserve -> Core.bundle.format(key, Strings.autoFixed(reading.seconds, 1));
            case power -> Core.bundle.format(key, Math.round(build.power.status * 100f));
            default -> Core.bundle.get(key);
        };
    }
}
