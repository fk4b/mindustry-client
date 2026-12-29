package mindustry.client.fallen;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;

import java.util.Arrays;

import static mindustry.Vars.*;

/** Observations are local to one squad. Dropping its assignment drops all enemy tracks. */
final class SquadDefense{
    private SquadDefense(){}

    private static boolean visibleEnemy(Unit u){
        return u.isValid() && !u.dead && u.team != player.team() && u.team != Team.derelict && !u.inFogTo(player.team());
    }

    static final class Ambush{
        final float ax, ay, bx, by, goalX, goalY;
        private IntMap<Vec2> previous = new IntMap<>(), next = new IntMap<>();

        Ambush(float ax, float ay, float bx, float by, float goalX, float goalY){
            this.ax = ax;
            this.ay = ay;
            this.bx = bx;
            this.by = by;
            this.goalX = goalX;
            this.goalY = goalY;
        }

        boolean crossed(){
            // Require consecutive visible samples. Seeing a new enemy on the far side is insufficient.
            boolean crossed = false;
            for(Unit u : Groups.unit){
                if(!visibleEnemy(u)) continue;
                Vec2 p = previous.get(u.id);
                if(p == null){
                    p = new Vec2(u.x, u.y);
                }else{
                    if(crosses(p.x, p.y, u.x, u.y)) crossed = true;
                    // Retain the side of approach only on the segment, never on its extension.
                    boolean onWire = side(u.x, u.y) == 0f && u.x >= Math.min(ax, bx) && u.x <= Math.max(ax, bx)
                        && u.y >= Math.min(ay, by) && u.y <= Math.max(ay, by);
                    if(!onWire) p.set(u.x, u.y);
                }
                next.put(u.id, p);
            }
            var swap = previous;
            previous = next;
            next = swap;
            next.clear();
            return crossed;
        }

        private float side(float x, float y){
            return (bx - ax) * (y - ay) - (by - ay) * (x - ax);
        }

        boolean crosses(float x, float y, float nx, float ny){
            return side(x, y) * side(nx, ny) < 0f
                && Intersector.intersectSegments(ax, ay, bx, by, x, y, nx, ny, null);
        }
    }

    static final class Front{
        static final int sectors = 5;
        private static final float updateTicks = 120f, calmTicks = 180f;
        final Rect area;
        final boolean horizontal;
        final float[] pressure = new float[sectors];
        private final float[] sample = new float[sectors], depth = new float[sectors], aim = new float[sectors];
        private float lastMove, lastThreat;
        boolean engaged;

        Front(float ax, float ay, float bx, float by){
            area = new Rect(Math.min(ax, bx), Math.min(ay, by), Math.abs(ax - bx), Math.abs(ay - by));
            horizontal = area.width >= area.height;
        }

        void centerLine(FloatSeq line){
            line.clear();
            float x = area.x + area.width / 2f, y = area.y + area.height / 2f;
            line.add(horizontal ? area.x : x, horizontal ? y : area.y);
            line.add(horizontal ? area.x + area.width : x, horizontal ? y : area.y + area.height);
        }

        boolean update(float now){
            Arrays.fill(sample, 0f);
            Arrays.fill(depth, 0f);
            float total = 0f;
            for(Unit u : Groups.unit){
                if(!visibleEnemy(u) || !area.contains(u.x, u.y)) continue;
                float x = (u.x - area.x) / area.width, y = (u.y - area.y) / area.height;
                int idx = Mathf.clamp((int)((horizontal ? x : y) * sectors), 0, sectors - 1);
                // Square root tempers the pull of a lone heavy unit without ignoring its strength.
                float weight = Mathf.sqrt(Math.max(1f, u.health + u.shield));
                sample[idx] += weight;
                depth[idx] += (horizontal ? y : x) * weight;
                total += weight;
            }
            if(total == 0f){
                if(!engaged || now - lastThreat < calmTicks) return false;
                engaged = false;
                Arrays.fill(pressure, 0f);
                return true;
            }
            lastThreat = now;
            if(engaged && now - lastMove < updateTicks) return false;
            float change = 0f;
            for(int i = 0; i < sectors; i++){
                depth[i] = sample[i] > 0f ? depth[i] / sample[i] : 0.5f;
                sample[i] /= total;
                change += Math.abs(sample[i] - pressure[i]) + sample[i] * Math.abs(depth[i] - aim[i]);
            }
            if(engaged && change < 0.2f) return false;
            engaged = true;
            lastMove = now;
            System.arraycopy(sample, 0, pressure, 0, sectors);
            System.arraycopy(depth, 0, aim, 0, sectors);
            return true;
        }

        /** Inverse cumulative distribution along the long axis. Keep 35% spread across the line. */
        void point(float fraction, Vec2 out){
            float along = fraction, across = 0.5f;
            if(engaged){
                for(int i = 0; i < sectors; i++){
                    float share = 0.35f / sectors + 0.65f * pressure[i];
                    if(fraction <= share || i == sectors - 1){
                        along = (i + Mathf.clamp(fraction / share)) / sectors;
                        across = Mathf.lerp(0.5f, aim[i], 0.7f);
                        break;
                    }
                    fraction -= share;
                }
            }
            out.set(area.x + (horizontal ? along : across) * area.width, area.y + (horizontal ? across : along) * area.height);
        }
    }
}
