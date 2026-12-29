package mindustry.input;

import arc.Core;
import arc.math.geom.Point2;
import arc.struct.*;
import mindustry.client.fallen.CustomBuildLogic;
import mindustry.client.utils.PlastaniumCrossings;
import mindustry.entities.units.BuildPlan;
import mindustry.entities.units.BuildPlan.BreakTarget;
import mindustry.game.EventType.*;
import mindustry.game.Team;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.distribution.ItemBridge;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Objects;

import static mindustry.Vars.*;
import static mindustry.client.ClientVars.*;

/** Undo one confirmed placement at a time, using normal build orders for deconstruction. */
final class BuildHistory{
    private static final int maxActions = 30, maxChanges = 16000;
    private final ArrayDeque<Action> actions = new ArrayDeque<>();
    private final IntMap<Started> constructing = new IntMap<>();
    private final Seq<Tile> footprint = new Seq<>();
    private int changes;

    record Result(int cancelled, int breaking, String notice){
        Result(String notice){
            this(0, 0, notice);
        }

        int total(){
            return cancelled + breaking;
        }
    }

    private record Started(Action owner, BuildPlan plan, Team team){}
    private record Replaced(BuildPlan plan, int index, boolean frozen){}
    private record Relink(BuildPlan plan, Object before, Object after){}

    private static class Action{
        final ObjectSet<BuildPlan> added = new ObjectSet<>();
        final LinkedHashMap<BuildPlan, BreakTarget> targets = new LinkedHashMap<>();
        final Seq<Replaced> replaced = new Seq<>();
        final Seq<Relink> links = new Seq<>();
        final Seq<Runnable> requests = new Seq<>();

        int size(){
            return added.size + replaced.size + links.size + requests.size;
        }
    }

    /** A short-lived snapshot while flushPlans merges, replaces or defers plans. */
    static class Recording{
        final Action action = new Action();
        final LinkedHashMap<BuildPlan, Integer> active = new LinkedHashMap<>(), frozen = new LinkedHashMap<>();

        Recording(){
            for(var p : player.unit().plans) active.put(p, active.size());
            for(var p : frozenPlans) frozen.put(p, frozen.size());
        }

        void relink(BuildPlan plan, Object value){
            if(!Objects.equals(plan.config, value)) action.links.add(new Relink(plan, plan.config, value));
        }

        void deferred(BuildPlan plan){
            action.added.add(plan);
        }

        void enqueue(Runnable request){
            configs.add(request);
            action.requests.add(request);
        }

        void diff(Iterable<BuildPlan> plans, LinkedHashMap<BuildPlan, Integer> previous, boolean wasFrozen){
            for(var plan : plans){
                if(previous.remove(plan) == null) action.added.add(plan);
            }
            previous.forEach((plan, index) -> action.replaced.add(new Replaced(plan, index, wasFrozen)));
        }
    }

    void clear(){
        actions.clear();
        constructing.clear();
        footprint.clear();
        changes = 0;
    }

    // The last builder may be an assistant. Attribute the start to an exact local plan,
    // before the game replaces the previous contents of the footprint with a scaffold.
    void beforeBuild(BlockBuildBeginEventBefore event){
        int pos = event.tile.pos();
        constructing.remove(pos);
        if(actions.isEmpty() || event.breaking || player == null || event.unit == null || event.unit != player.unit()
            || event.team != player.team() || event.newBlock == null || !event.newBlock.hasBuilding()) return;

        // Never turn a repair or an upgrade of an existing structure into a demolition.
        if(event.tile.getLinkedTilesAs(event.newBlock, footprint).contains(t -> t.build != null)) return;
        var queue = event.unit.plans;
        for(int i = 0; i < queue.size; i++){
            BuildPlan plan = queue.get(i);
            if(plan.breaking || plan.x != event.tile.x || plan.y != event.tile.y || plan.block != event.newBlock
                || plan.block.rotate && plan.rotation != event.rotation) continue;
            for(Action action : actions){
                if(action.added.contains(plan)){
                    constructing.put(pos, new Started(action, plan, event.team));
                    return;
                }
            }
        }
    }

    void buildBegan(BlockBuildBeginEvent event){
        Started start = constructing.get(event.tile.pos());
        if(start != null && event.tile.build instanceof ConstructBuild cb && cb.current == start.plan.block){
            start.owner.targets.put(start.plan, new BreakTarget(cb));
        }
    }

    void buildEnded(BlockBuildEndEvent event){
        Started start = constructing.remove(event.tile.pos());
        var build = event.tile.build;
        if(start != null && !event.breaking && event.team == start.team && build != null && build.tile == event.tile
            && build.team == start.team && build.block == start.plan.block){
            start.owner.targets.put(start.plan, new BreakTarget(build));
        }
    }

    private void discard(Action action){
        changes -= action.size();
        var it = constructing.entries();
        while(it.hasNext()){
            if(it.next().value.owner == action) it.remove();
        }
    }

    Recording start(){
        if(mobile || !Core.settings.getBool("buildhistory", true) || player == null || player.dead()){
            clear();
            return null;
        }
        return new Recording();
    }

    void finish(Recording r){
        if(r == null) return;
        r.diff(player.unit().plans, r.active, false);
        r.diff(frozenPlans, r.frozen, true);
        Action action = r.action;
        if(action.size() == 0) return;
        actions.addLast(action);
        changes += action.size();
        while(actions.size() > maxActions || (changes > maxChanges && actions.size() > 1)){
            discard(actions.removeFirst());
        }
    }

    Result undo(){
        if(!Core.settings.getBool("buildhistory", true)){
            clear();
            return new Result("client.buildhistory.empty");
        }
        if(player == null || player.dead()) return new Result("client.buildhistory.empty");
        var queue = player.unit().plans;
        boolean skipped = false;
        while(!actions.isEmpty()){
            if(!actions.peekLast().targets.isEmpty()){
                // Skipping an expired queue edit must never demolish an earlier placement.
                if(skipped) return new Result("client.buildhistory.skipped");
                if(!player.isBuilder()) return new Result("client.buildhistory.builder");
            }
            Action action = actions.removeLast();
            discard(action);
            int count = 0;
            // Only remove these exact objects. A later plan may occupy the same tile.
            IntSet removed = new IntSet();
            for(int i = queue.size - 1; i >= 0; i--){
                var plan = queue.get(i);
                if(action.added.contains(plan)){
                    queue.removeIndex(i);
                    // A completed plan can stay in the queue until the next validation tick.
                    if(action.targets.containsKey(plan)) continue;
                    removed.add(Point2.pack(plan.x, plan.y));
                    count++;
                }
            }
            for(int i = frozenPlans.size - 1; i >= 0; i--){
                var plan = frozenPlans.get(i);
                if(action.added.contains(plan)){
                    frozenPlans.remove(i);
                    if(action.targets.containsKey(plan)) continue;
                    removed.add(Point2.pack(plan.x, plan.y));
                    count++;
                }
            }
            count += CustomBuildLogic.cancelPending(action.added);
            count += PlastaniumCrossings.cancelPending(action.added, removed);
            for(var request : action.requests) if(configs.remove(request)) count++;
            for(int i = action.links.size - 1; i >= 0; i--){
                Relink link = action.links.get(i);
                if(link.plan.block instanceof ItemBridge && queue.contains(link.plan, true) && Objects.equals(link.plan.config, link.after)){
                    link.plan.config = link.before;
                    count++;
                }
            }
            if(count == 0 && action.targets.isEmpty()){
                skipped = true;
                continue;
            }

            // Restore an overwritten plan only if its replacement was still in the queue.
            if(action.replaced.any()){
                Seq<BuildPlan> active = new Seq<>();
                queue.each(active::add);
                for(var prior : action.replaced){
                    BuildPlan plan = prior.plan;
                    if(!removed.contains(Point2.pack(plan.x, plan.y))) continue;
                    var dest = prior.frozen ? frozenPlans : active;
                    if(!dest.contains(other -> other.samePos(plan) && other.breaking == plan.breaking)){
                        dest.insert(Math.min(prior.index, dest.size), plan);
                    }
                }
                queue.clear();
                active.each(queue::addLast);
            }
            int breaking = queueBreaks(action);
            return new Result(count, breaking, count + breaking == 0 ? "client.buildhistory.skipped" : null);
        }
        return new Result(skipped ? "client.buildhistory.skipped" : "client.buildhistory.empty");
    }

    private int queueBreaks(Action action){
        if(action.targets.isEmpty()) return 0;
        // Preserve other orders, including frozen ones covering only part of a multiblock.
        IntSet occupied = new IntSet();
        var queue = player.unit().plans;
        for(var plan : queue) markOccupied(plan, occupied);
        for(var plan : frozenPlans) markOccupied(plan, occupied);
        int count = 0;
        for(BreakTarget target : action.targets.values()){
            Tile tile = world.tile(target.pos());
            if(!target.matches(tile, player.team()) || tile.build.id != target.id() || !occupied.add(target.pos())
                || !Build.validBreak(player.team(), tile.x, tile.y)) continue;

            var plan = new BuildPlan(tile.x, tile.y);
            plan.breakTarget = target;
            // InputHandler rebuilds the plan tree once after the whole batch.
            queue.addLast(plan);
            count++;
        }
        return count;
    }

    private void markOccupied(BuildPlan plan, IntSet occupied){
        Tile tile = plan.tile();
        if(tile == null || plan.block == null) return;
        tile.getLinkedTilesAs(plan.block, t -> {
            if(t.build != null) occupied.add(t.build.pos());
        });
    }
}
