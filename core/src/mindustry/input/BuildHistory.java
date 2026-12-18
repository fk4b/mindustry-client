package mindustry.input;

import arc.Core;
import arc.math.geom.Point2;
import arc.struct.*;
import mindustry.client.fallen.CustomBuildLogic;
import mindustry.client.utils.PlastaniumCrossings;
import mindustry.entities.units.BuildPlan;
import mindustry.world.blocks.distribution.ItemBridge;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Objects;

import static mindustry.Vars.*;
import static mindustry.client.ClientVars.*;

/** Undo one confirmed placement at a time. Never issue world edits to undo finished work. */
final class BuildHistory{
    private static final int maxActions = 30, maxChanges = 16000;
    private final ArrayDeque<Action> actions = new ArrayDeque<>();
    private int changes;

    private record Replaced(BuildPlan plan, int index, boolean frozen){}
    private record Relink(BuildPlan plan, Object before, Object after){}

    private static class Action{
        final ObjectSet<BuildPlan> added = new ObjectSet<>();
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
        changes = 0;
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
            changes -= actions.removeFirst().size();
        }
    }

    int undo(){
        if(!Core.settings.getBool("buildhistory", true)){
            clear();
            return 0;
        }
        if(player == null || player.dead()) return 0;
        var queue = player.unit().plans;
        while(!actions.isEmpty()){
            Action action = actions.removeLast();
            changes -= action.size();
            int count = 0;
            // Only remove these exact objects. A later plan may occupy the same tile.
            IntSet removed = new IntSet();
            for(int i = queue.size - 1; i >= 0; i--){
                var plan = queue.get(i);
                if(action.added.contains(plan)){
                    queue.removeIndex(i);
                    removed.add(Point2.pack(plan.x, plan.y));
                    count++;
                }
            }
            for(int i = frozenPlans.size - 1; i >= 0; i--){
                var plan = frozenPlans.get(i);
                if(action.added.contains(plan)){
                    frozenPlans.remove(i);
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
            if(count == 0) continue;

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
            return count;
        }
        return 0;
    }
}
