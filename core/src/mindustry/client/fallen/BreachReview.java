package mindustry.client.fallen;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.*;

import java.util.ArrayDeque;

import static mindustry.Vars.*;
import static mindustry.client.fallen.DefenseReplay.*;

/** Analysis is deferred until the report is opened and only reads the recorded, visible state. */
final class BreachReview{
    static final int maxIncidents = 6, window = 5 * 60;
    record Incident(Frame[] clip, Hit loss, int wave, int count){
        double tick(){ return clip[clip.length - 1].tick; }
    }

    /** Nearby losses form one episode. Keep the more important loss as the playback focus. */
    static final class Archive{
        final ArrayDeque<Incident> entries = new ArrayDeque<>();

        void clear(){
            entries.clear();
        }

        void record(ArrayDeque<Frame> frames, int wave){
            Frame last = frames.getLast();
            Frame[] clip = null;
            for(Hit hit : last.hits){
                if(!hit.destroyed()) continue;
                Incident nearby = null;
                for(Incident old : entries){
                    if(old.wave != wave || last.tick - old.tick() > 4 * 60) continue;
                    if(Mathf.within(Point2.x(old.loss.pos()), Point2.y(old.loss.pos()),
                        Point2.x(hit.pos()), Point2.y(hit.pos()), 12f)){
                        nearby = old;
                        break;
                    }
                }
                int count = 1;
                if(nearby != null){
                    entries.remove(nearby);
                    count += nearby.count;
                    if(priority(nearby.loss.block()) >= priority(hit.block())){
                        entries.addFirst(new Incident(nearby.clip, nearby.loss, wave, count));
                        continue;
                    }
                }
                if(clip == null){
                    int n = 0;
                    for(Frame f : frames) if(last.tick - f.tick <= window) n++;
                    clip = new Frame[n];
                    int index = 0;
                    for(Frame f : frames) if(last.tick - f.tick <= window) clip[index++] = f;
                }
                entries.addFirst(new Incident(clip, hit, wave, count));
                if(entries.size() > maxIncidents) entries.removeLast();
            }
        }

        private int priority(Block block){
            return block instanceof CoreBlock ? 3 : block instanceof BaseTurret ? 2 : block.solid ? 1 : 0;
        }
    }

    record Point(float x, float y, boolean covered){}
    final Seq<Point> path = new Seq<>();
    final IntSeq dry = new IntSeq(), blackouts = new IntSeq(), disabled = new IntSeq();
    UnitType nearest;
    int covering;
    float gapSeconds;
    boolean partial, insufficient;

    BreachReview(Incident incident){
        Frame[] clip = incident.clip;
        for(Frame f : clip) partial |= f.limited;
        // The last frame already lacks the destroyed building. Diagnose the last intact snapshot.
        int last = clip.length - 2;
        if(last < 0 || clip[last + 1].tick - clip[last].tick > 60){
            insufficient = true;
            return;
        }
        Frame before = clip[last];
        Hit hit = incident.loss;
        float x = Point2.x(hit.pos()) * tilesize + hit.block().offset;
        float y = Point2.y(hit.pos()) * tilesize + hit.block().offset;
        float best = Mathf.sqr(24f * tilesize);
        int target = -1;
        for(int i = 0; i < before.units.size; i += 2){
            if(before.units.items[i + 1] >= 0) continue;
            int k = i / 2 * 3;
            float dst = Mathf.dst2(x, y, before.positions.items[k], before.positions.items[k + 1]);
            if(dst <= best){
                best = dst;
                target = i;
            }
        }
        if(target < 0){
            // Without a visible contact, only report problems in the vicinity of the loss.
            coverage(before, x, y, false, true);
            return;
        }
        int id = before.units.items[target], type = before.units.items[target + 1];
        nearest = content.unit(~type);
        double start = -1d;
        for(int i = last; i >= 0; i--){
            Frame f = clip[i];
            if(i < last && clip[i + 1].tick - f.tick > 2 * interval) break;
            int j = 0;
            while(j < f.units.size && (f.units.items[j] != id || f.units.items[j + 1] != type)) j += 2;
            if(j == f.units.size) break; // never connect across fog or a missing sample
            float tx = f.positions.items[j / 2 * 3], ty = f.positions.items[j / 2 * 3 + 1];
            boolean covered = coverage(f, tx, ty, f.airborne.get(j / 2), i == last);
            path.add(new Point(tx, ty, covered));
            if(covered || f.limited){
                start = -1d;
            }else{
                if(start < 0) start = f.tick;
                gapSeconds = Math.max(gapSeconds, (float)((start - f.tick) / 60d));
            }
        }
    }

    /** Range is sampled with the loaded ammo. This estimates coverage, not hits or the attacker's identity. */
    private boolean coverage(Frame frame, float x, float y, boolean air, boolean details){
        boolean found = false;
        int rangeIndex = 0;
        for(int i = 0; i < frame.buildings.size; i += 2){
            int pos = frame.buildings.items[i], code = frame.buildings.items[i + 1], status = code >>> 16;
            if(status < turret) continue;
            float radius = frame.ranges.items[rangeIndex++];
            if(!(content.block(code & 0xffff) instanceof Turret gun)) continue;
            if(nearest != null && !(air ? gun.targetAir : gun.targetGround)) continue;
            float bx = Point2.x(pos) * tilesize + gun.offset, by = Point2.y(pos) * tilesize + gun.offset;
            if(!Mathf.within(x, y, bx, by, radius + (nearest == null ? 0f : nearest.hitSize / 1.9f))) continue;
            if(status == turret || status == firing){
                if(!details) return true;
                found = true;
                covering++;
            }else if(details){
                if(status == empty) dry.add(pos);
                if(status == unpowered) blackouts.add(pos);
                if(status == offline) disabled.add(pos);
            }
        }
        return found;
    }
}
