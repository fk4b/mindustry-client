package mindustry.client.ui;

import arc.*;
import arc.graphics.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import mindustry.gen.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

/** Right-click AFK on the mining panel. The on/off switch remains independent of the task preferences. */
final class AfkDialog extends BaseDialog{
    private final AfkController afk;
    private final Table list = new Table();

    AfkDialog(AfkController afk){
        super("@client.afk.settings");
        this.afk = afk;
        addCloseButton();
        cont.pane(list).scrollX(false).grow();
        shown(this::rebuild);
        onResize(this::rebuild);
    }

    private void rebuild(){
        list.clear();
        float width = Math.min(490f, Core.graphics.getWidth() / Scl.scl(1f) - 48f);
        list.defaults().width(width).left().pad(4f);
        boolean smart = Core.settings.getBool(AfkController.smart, false);
        list.check("@client.afk.smart", smart, enabled -> {
            Core.settings.put(AfkController.smart, enabled);
            rebuild();
        }).row();
        list.add(smart ? "@client.afk.hint" : "@client.afk.classic").wrap().color(Color.lightGray).row();
        if(!smart) return;

        for(int i = 0; i < afk.order.size; i++){
            int index = i;
            var task = afk.order.get(index);
            list.table(Styles.black6, row -> {
                row.margin(5f);
                row.add(Integer.toString(index + 1)).color(Color.lightGray).width(28f);
                row.check("@client.afk." + task.name(), task.enabled(), enabled -> Core.settings.put(task.key(), enabled))
                    .growX().wrapLabel(true).get().left();
                row.button(Icon.upOpen, Styles.cleari, () -> move(index, -1)).size(40f).disabled(index == 0);
                row.button(Icon.downOpen, Styles.cleari, () -> move(index, 1)).size(40f).disabled(index == afk.order.size - 1);
            }).row();
        }

        list.table(row -> {
            row.add("@client.afk.hp").left().growX().wrap();
            row.label(() -> afk.threshold() + "%").right().padLeft(8f);
        }).row();
        var slider = new Slider(5, 85, 5, false);
        slider.setValue(afk.threshold());
        slider.changed(() -> Core.settings.put(AfkController.thresholdKey, (int)slider.getValue()));
        slider.setDisabled(!AfkController.Task.retreat.enabled());
        list.add(slider).update(s -> s.setDisabled(!AfkController.Task.retreat.enabled())).row();
        list.add("@client.afk.retreat.hint").wrap().color(Color.lightGray).row();
        list.button("@settings.reset", Icon.refresh, () -> {
            afk.order.clear();
            for(var task : AfkController.Task.values()){
                afk.order.add(task);
                Core.settings.remove(task.key());
            }
            Core.settings.remove(AfkController.thresholdKey);
            Core.settings.remove(AfkController.orderKey);
            rebuild();
        }).height(50f).row();
    }

    private void move(int index, int delta){
        afk.order.swap(index, index + delta);
        Core.settings.put(AfkController.orderKey, afk.order.toString(","));
        rebuild();
    }
}
