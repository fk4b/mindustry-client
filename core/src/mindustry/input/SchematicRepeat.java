package mindustry.input;

import arc.math.geom.Point2;
import arc.struct.*;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Unit;
import mindustry.world.Build;

import static mindustry.Vars.*;
import static mindustry.client.ClientVars.frozenPlans;

/** One straight row of complete, non-destructive schematic copies. */
public final class SchematicRepeat{
    private static final int maxPlans = 4096, maxTiles = 16384, maxCopies = 256;
    private final InputHandler input;
    private final int anchorX, anchorY;
    private final IntSet occupied = new IntSet();
    final Seq<BuildPlan> accepted = new Seq<>();
    final Seq<BuildPlan> template;
    final Unit builder = player.unit();
    private int limit;
    int total, ready;
    boolean capped;

    private SchematicRepeat(InputHandler input, int x, int y){
        this.input = input;
        anchorX = x;
        anchorY = y;
        template = input.selectPlans.copy();
    }

    public static SchematicRepeat begin(InputHandler input, int x, int y){
        if(input.selectPlans.isEmpty() || input.selectPlans.size > maxPlans) return null;
        var drag = new SchematicRepeat(input, x, y);
        // Terrain schematics may intentionally stack multiple layers on a tile. Leave those
        // to ordinary placement instead of treating a floor, ore or wall as a building.
        for(var plan : drag.template){
            if(plan.breaking || plan.block == null || !plan.block.hasBuilding() || plan.block.isFloor()
                || !drag.reserve(plan) || drag.occupied.size > maxTiles) return null;
        }
        drag.limit = Math.min(maxCopies, Math.min(maxPlans / drag.template.size, maxTiles / drag.occupied.size));
        drag.update(x, y);
        return drag;
    }

    /** The template stays at the drag origin, including when rotated or flipped. */
    public void update(int x, int y){
        int dx = x - anchorX, dy = y - anchorY;
        boolean horizontal = Math.abs(dx) >= Math.abs(dy);
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for(var plan : template){
            int center = horizontal ? plan.x : plan.y;
            min = Math.min(min, center - (plan.block.size - 1) / 2);
            max = Math.max(max, center + plan.block.size / 2);
        }
        int pitch = max - min + 1;
        int distance = horizontal ? dx : dy;
        int requested = 1 + Math.abs(distance) / pitch;
        total = Math.min(requested, limit);
        capped = requested > limit;
        int step = distance < 0 ? -pitch : pitch;

        // Keep the existing selection object for quadtree, linked-block previews and costs.
        var plans = input.selectPlans;
        plans.truncate(total * template.size);
        for(int i = template.size; i < total * template.size; i++){
            var original = template.get(i % template.size);
            if(i == plans.size) plans.add(original.copy());
            var copy = plans.get(i);
            int offset = (i / template.size) * step;
            copy.x = original.x + (horizontal ? offset : 0);
            copy.y = original.y + (horizontal ? 0 : offset);
            copy.rotation = original.rotation;
            // Link coordinates in schematic configs are relative to their own block.
            copy.config = original.config;
        }
        validate();
    }

    private boolean reserve(BuildPlan plan){
        int size = plan.block.size, off = (size - 1) / 2;
        boolean clear = true;
        for(int x = plan.x - off; x < plan.x - off + size; x++){
            for(int y = plan.y - off; y < plan.y - off + size; y++){
                clear &= occupied.add(Point2.pack(x, y));
            }
        }
        return clear;
    }

    private boolean fits(BuildPlan plan){
        int size = plan.block.size, off = (size - 1) / 2;
        for(int x = plan.x - off; x < plan.x - off + size; x++){
            for(int y = plan.y - off; y < plan.y - off + size; y++){
                var tile = world.tile(x, y);
                if(tile == null || tile.build != null || occupied.contains(tile.pos())) return false;
            }
        }
        return Build.validPlaceIgnoreUnits(plan.block, player.team(), plan.x, plan.y, plan.rotation, true, true)
            && Build.validPlaceCoreRange(plan.block, player.team(), plan.x, plan.y);
    }

    private void validate(){
        occupied.clear();
        for(var plan : builder.plans) if(plan.block != null) reserve(plan);
        for(var plan : frozenPlans) if(plan.block != null) reserve(plan);
        accepted.clear();
        ready = 0;
        var plans = input.selectPlans;
        for(int start = 0; start < plans.size; start += template.size){
            int end = start + template.size;
            boolean valid = true;
            for(int i = start; i < end && valid; i++) valid = fits(plans.get(i));
            for(int i = start; i < end; i++){
                var plan = plans.get(i);
                plan.cachedValid = valid;
                if(valid) accepted.add(plan);
            }
            if(valid) ready++;
        }
    }

    public void finish(boolean commit){
        if(commit && builder == player.unit() && !player.dead()){
            // Recheck the live world and both queues immediately before the single undoable flush.
            validate();
            input.flushPlans(accepted, input.isFreezeQueueing, false, false);
        }
        input.selectPlans.set(template);
    }
}
