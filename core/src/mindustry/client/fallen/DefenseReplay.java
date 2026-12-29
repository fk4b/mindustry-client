package mindustry.client.fallen;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.storage.*;

import java.util.ArrayDeque;
import java.util.BitSet;

import static mindustry.Vars.*;

/** A bounded, local combat history. Published frames never refer to live units, buildings or event objects. */
public final class DefenseReplay{
    static final int interval = 15, duration = 20 * 60, maxFrames = duration / interval + 1;
    static final int maxUnits = 2048, maxBuildings = 4096, maxHits = 64;
    static final int wall = 0, core = 1, shield = 2, turret = 3, firing = 4, empty = 5, offline = 6, unpowered = 7;
    private static final History history = new History();
    private static boolean initialized;
    private static ReplayDialog dialog;

    private DefenseReplay(){}

    record Hit(int pos, Block block, boolean destroyed){}

    static final class Frame{
        final double tick;
        // Unit ID and signed type (negative for enemies), then x, y, angle in the parallel array.
        final IntSeq units = new IntSeq();
        final FloatSeq positions = new FloatSeq();
        final BitSet airborne = new BitSet();
        // Pairs of packed tile position and block ID with a status byte above it.
        final IntSeq buildings = new IntSeq();
        final FloatSeq ranges = new FloatSeq();
        final Seq<Hit> hits = new Seq<>();
        boolean limited;

        Frame(double tick){
            this.tick = tick;
        }

        void capture(Team team){
            for(Unit unit : Groups.unit){
                if(!unit.isValid() || unit.team == Team.derelict || !unit.type.drawMinimap || unit.inFogTo(team)) continue;
                if(units.size >= maxUnits * 2){
                    limited = true;
                    break;
                }
                if(unit.isFlying()) airborne.set(units.size / 2);
                units.add(unit.id, unit.team == team ? unit.type.id : ~unit.type.id);
                positions.add(unit.x, unit.y);
                positions.add(unit.rotation);
            }

            var builds = team.data().buildings;
            for(int i = 0; i < builds.size; i++){
                var build = builds.get(i);
                int status;
                if(build instanceof TurretBuild gun){
                    if(!gun.enabled) status = offline;
                    else if(gun.block.consPower != null && (gun.power == null || gun.power.status < 0.001f)) status = unpowered;
                    else if(TurretReadiness.empty(gun)) status = empty;
                    else status = gun.wasShooting ? firing : turret;
                }else if(build.block instanceof Wall){
                    status = wall;
                }else if(build.block instanceof CoreBlock){
                    status = core;
                }else if(build.block instanceof ForceProjector){
                    status = shield;
                }else{
                    continue;
                }
                if(buildings.size >= maxBuildings * 2){
                    limited = true;
                    break;
                }
                buildings.add(build.pos(), (build.block.id & 0xffff) | (status << 16));
                if(build instanceof TurretBuild gun) ranges.add(gun.range());
            }
        }
    }

    static final class History{
        final ArrayDeque<Frame> frames = new ArrayDeque<>();
        final IntMap<Hit> pending = new IntMap<>();
        final BreachReview.Archive incidents = new BreachReview.Archive();
        Team team;
        boolean overflow;

        void clear(){
            frames.clear();
            incidents.clear();
            pending.clear();
            overflow = false;
            team = null;
        }

        void hit(int pos, Block block, boolean destroyed){
            Hit old = pending.get(pos);
            if(old != null && (!destroyed || old.destroyed)) return;
            if(old == null && pending.size >= maxHits){
                overflow = true;
                return;
            }
            pending.put(pos, new Hit(pos, block, destroyed));
        }

        void append(Frame frame){
            for(Hit hit : pending.values()) frame.hits.add(hit);
            pending.clear();
            frame.limited |= overflow;
            overflow = false;
            frames.addLast(frame);
            while(frames.size() > maxFrames || frame.tick - frames.getFirst().tick > duration){
                frames.removeFirst();
            }
        }

        Frame[] snapshot(){
            return frames.toArray(new Frame[0]);
        }
    }

    private static boolean enabled(){
        return Core.settings.getBool("defensereplay", true);
    }

    public static void init(){
        if(initialized) return;
        initialized = true;
        Events.on(WorldLoadEvent.class, e -> reset());
        Events.on(ResetEvent.class, e -> reset());
        Events.run(Trigger.update, DefenseReplay::update);
        Events.on(BuildDamageEvent.class, e -> {
            Building build = e.build;
            if(build != null && !build.dead && history.team == build.team && player != null && player.team() == history.team){
                history.hit(build.pos(), build.block, false);
            }
        });
        Events.on(BlockDestroyEvent.class, e -> {
            if(e.tile.build != null && e.tile.team() == history.team && player != null && player.team() == history.team){
                history.hit(e.tile.pos(), e.tile.block(), true);
            }
        });
    }

    static void reset(){
        history.clear();
        if(dialog != null && dialog.isShown()) dialog.hide();
    }

    static void update(){
        if(!state.isGame() || player == null || !enabled()){
            if(history.team != null) reset();
            return;
        }

        Frame last = history.frames.peekLast();
        if(history.team != player.team() || last != null && state.tick < last.tick){
            reset();
            history.team = player.team();
            last = null;
        }
        if(last == null || state.tick - last.tick >= interval) capture();
    }

    private static void capture(){
        Frame frame = new Frame(state.tick);
        frame.capture(history.team);
        history.append(frame);
        if(frame.hits.any()) history.incidents.record(history.frames, state.rules.waves ? Math.max(0, state.wave - 1) : 0);
    }

    public static void toggleRecording(){
        boolean on = !enabled();
        Core.settings.put("defensereplay", on);
        if(!on) reset();
        ui.showInfoFade(Core.bundle.get(on ? "client.replay.started" : "client.replay.stopped"));
    }

    public static void open(){
        show(false);
    }

    public static void review(){
        show(true);
    }

    private static void show(boolean review){
        if(!state.isGame() || player == null) return;
        if(!enabled()){
            ui.showInfoFade(Core.bundle.get("client.replay.disabled"));
            return;
        }
        update();
        if(history.pending.size > 0) capture();
        if(review && history.incidents.entries.isEmpty()){
            ui.showInfoFade(Core.bundle.get("client.breach.none"));
            return;
        }
        if(!review && history.frames.size() < 2){
            ui.showInfoFade(Core.bundle.get("client.replay.wait"));
            return;
        }
        if(dialog == null) dialog = new ReplayDialog();
        if(dialog.isShown()) return;
        if(review) dialog.review(history.incidents.entries.toArray(new BreachReview.Incident[0]));
        else dialog.play(history.snapshot());
    }
}
