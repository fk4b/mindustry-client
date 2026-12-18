package mindustry.client.ui;

import arc.*;
import arc.math.*;
import arc.math.geom.Position;
import arc.struct.*;
import arc.util.*;
import mindustry.client.navigation.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Chooses a navigation task without changing the player's manual mining or building switches. */
public final class AfkController{
    public enum Task{
        retreat, build, repair, mine;

        String key(){
            return "afk-task-" + name();
        }

        boolean enabled(){
            return Core.settings.getBool(key(), true);
        }
    }

    static final String smart = "afk-smart", orderKey = "afk-order", thresholdKey = "afk-retreat-hp";
    final Seq<Task> order = new Seq<>();
    private @Nullable Unit unit;
    private @Nullable Building refuge;
    private @Nullable Path owned;
    private @Nullable MinePath suspended;
    private boolean suspendedRepeat, retreating, resumeRepair;

    public AfkController(){
        for(String name : Core.settings.getString(orderKey, "").split(",")){
            for(Task task : Task.values()){
                if(task.name().equals(name)) order.addUnique(task);
            }
        }
        for(Task task : Task.values()) order.addUnique(task);
    }

    public boolean enabled(){
        return Core.settings.getBool("afkmode");
    }

    public void setEnabled(boolean enabled){
        if(enabled == enabled()) return;
        Core.settings.put("afkmode", enabled);
        if(enabled){
            // A running !mine command can have its own ore list and cap. Restore that exact path.
            if(Navigation.currentlyFollowing instanceof MinePath mine){
                suspended = mine;
                suspendedRepeat = Path.repeat;
                Navigation.stopFollowing();
                if(player.unit() != null) player.unit().mineTile = null;
            }
        }else{
            stopOwned();
            if(suspended != null && Navigation.currentlyFollowing == null){
                Navigation.follow(suspended, suspendedRepeat);
            }
            reset();
        }
    }

    void forgetMining(){
        suspended = null;
    }

    /** A saved AFK preference may carry over to another map, but the old paths must not. */
    public void reset(){
        stopOwned();
        suspended = null;
        unit = null;
        refuge = null;
        retreating = resumeRepair = false;
    }

    private void stopOwned(){
        if(owned != null && owned == Navigation.currentlyFollowing){
            if(owned instanceof MinePath && unit != null && player != null && player.unit() == unit){
                unit.mineTile = null;
                player.boosting = false;
            }
            Navigation.stopFollowing();
        }
        owned = null;
    }

    int threshold(){
        return Mathf.clamp(Core.settings.getInt(thresholdKey, 40), 5, 85);
    }

    /** Re-evaluate the highest available task periodically rather than scanning the queue every frame. */
    public void update(boolean building, Seq<Item> ores){
        if(!enabled() || Navigation.isPaused) return;
        if(player == null || player.dead() || player.unit() == null || !state.isGame()){
            reset();
            return;
        }
        if(unit != player.unit()){
            if(unit != null) reset();
            unit = player.unit();
        }

        boolean custom = Core.settings.getBool(smart, false);
        Path current = Navigation.currentlyFollowing;
        if(current != null && current != owned){
            // Respect other navigation commands. Classic AFK also accepts the panel's repair/build buttons.
            if(custom || !(current instanceof RepairPath || current instanceof BuildPath || current instanceof MinePath)) return;
            owned = current;
            resumeRepair = current instanceof RepairPath;
        }

        Task next = custom ? choose(building, ores) : classic(building);
        if(next == Task.mine && ores.isEmpty()) next = null;
        if(next == null){
            stopOwned();
            return;
        }

        Path path = switch(next){
            case retreat -> current instanceof RetreatPath ? current : new RetreatPath();
            case build -> current instanceof BuildPath ? current : BuildPath.Self();
            case repair -> current instanceof RepairPath ? current : new RepairPath();
            // A negative cap prevents MinePath from starting an unrelated BuildPath when the core fills up.
            case mine -> current instanceof MinePath mine && mine.getItems().equals(ores) ? mine :
                new MinePath(ores.copy(), -1, false, "");
        };
        if(path instanceof RetreatPath retreat) retreat.destination = refuge;
        if(path == current) return;
        stopOwned();
        owned = path;
        Navigation.follow(path, next == Task.repair || next == Task.mine);
    }

    private @Nullable Task classic(boolean building){
        retreating = false;
        if(building && unit.canBuild() && player.core() != null && BuildPath.anyAffordable()) return Task.build;
        if(!unit.plans.isEmpty()) resumeRepair = false;
        if(resumeRepair) return Task.repair;
        return player.core() != null && unit.canMine() ? Task.mine : null;
    }

    private @Nullable Task choose(boolean building, Seq<Item> ores){
        retreating = Task.retreat.enabled() && (retreating ? unit.healthf() < 0.9f : unit.healthf() <= threshold() / 100f);
        refuge = retreating ? retreatTarget() : null;
        for(Task task : order){
            if(!task.enabled()) continue;
            boolean available = switch(task){
                case retreat -> refuge != null;
                case build -> building && unit.canBuild() && player.core() != null && BuildPath.anyAffordable();
                case repair -> unit.type.canHeal && indexer.getDamaged(unit.team).any();
                case mine -> canMine(ores);
            };
            if(available) return task;
        }
        return null;
    }

    private boolean canMine(Seq<Item> ores){
        var core = player.closestCore();
        if(!unit.canMine() || core == null) return false;
        for(Item item : ores){
            if(unit.canMine(item) && core.items.get(item) < core.storageCapacity &&
                ((unit.type.mineFloor && indexer.hasOre(item)) || (unit.type.mineWalls && indexer.hasWallOre(item)))) return true;
        }
        return false;
    }

    private @Nullable Building retreatTarget(){
        Building best = null;
        for(Building station : indexer.getFlagged(unit.team, BlockFlag.repair)){
            // Idle stations can have zero efficiency. Potential efficiency also accounts for missing ozone.
            if(!station.isValid() || !station.enabled || !station.canConsume() || station.isHealSuppressed()) continue;
            if(best == null || station.dst2(unit) < best.dst2(unit)) best = station;
        }
        return best == null ? player.closestCore() : best;
    }

    private static class RetreatPath extends Path{
        @Nullable Building destination;

        @Override public void follow(){
            if(destination != null && destination.isValid() && !player.within(destination, 3f * tilesize)){
                goTo(destination, 2f * tilesize);
            }
        }

        @Override public void setShow(boolean show){}
        @Override public boolean getShow(){ return false; }
        @Override public float progress(){ return 0f; }
        @Override public void reset(){}
        @Override public Position next(){ return destination; }
    }
}
