package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.*;

/** Read-only status refresh. Only the explicit confirmation button can send an assignment. */
final class CheeseScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final KeeperScreen parent;
    private final BlockPos work,floorHint;
    private final String name;
    private CheesePage list;
    private CheesePage.Selection selection;
    private Request waiting,approval;
    private CompoundTag seen;
    private UUID tracking;
    private Component problem,tooltip;
    private String estimate="",status="";
    private int x,y,index,ticks;
    private boolean started;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    CheeseScreen(KeeperScreen parent,BlockPos work,String name,BlockPos floorHint) {
        super(tr("cheese_open"));
        this.parent=parent;
        this.work=work;
        this.floorHint=floorHint;
        this.name=name;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {parent.onClose();}
    @Override protected void init() {
        x=(width-312)/2;
        y=(height-226)/2;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    void resume() {
        started=false;
        minecraft.setScreen(this);
    }
    private void open(boolean cellar) {
        if (list==null || seen!=getMenu().landPage()) {fail(tr("cheese_changed"));return;}
        minecraft.setScreen(cellar?new CellarScreen(this,list.worker(),name,work,floorHint)
                :new MilkRunScreen(this,list.worker(),name));
    }
    private void refresh() {send(CheesePage.list(getMenu().containerId,getMenu().corePos(),work));}
    private void review() {
        selection=list.select(getMenu().containerId,getMenu().corePos(),index);
        if (selection!=null) send(selection.quote());
    }
    private void sign() {
        if (approval==null || seen!=getMenu().landPage() || !approval.equals(selection.approval(seen))
                || !estimate.equals(seen.getString("Estimate"))) {fail(tr("cheese_changed"));return;}
        send(approval);
    }
    private void send(Request request) {
        if (waiting!=null) return;
        if (request.action()!=CHEESE_LIST && seen!=getMenu().landPage()) {fail(tr("cheese_changed"));return;}
        seen=getMenu().landPage();
        problem=null;approval=null;ticks=0;waiting=request;
        PacketDistributor.sendToServer(request);
        buttons();
    }
    private void fail(Component message) {
        problem=message;
        waiting=approval=null;
        tracking=null;
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var response=getMenu().landPage();
        if (waiting==null) {
            if (problem!=null) return;
            if (seen!=response) {fail(tr("cheese_changed"));return;}
            if (tracking!=null && ++ticks>=60) refresh();
            return;
        }
        var action=waiting.action();
        if (response==null || response==seen || !action.name().equals(response.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!response.getBoolean("Success") || response.contains("Error")) {
            var reason=response.getString("Error");
            fail(reason.isBlank()?tr("cheese_changed"):Component.literal(reason));
            return;
        }
        if (action==CHEESE_LIST) {
            var fresh=CheesePage.read(work,response);
            if (fresh==null || list!=null && !list.worker().equals(fresh.worker())
                    || tracking!=null && !tracking.equals(fresh.order())) {fail(tr("cheese_changed"));return;}
            list=fresh;
            tracking=fresh.active()?fresh.order():null;
            status=fresh.status();
            index=0;
            if (!fresh.active()) for (int i=0;i<fresh.barrels().size();i++) {
                if (fresh.barrels().get(i).ready()) {index=i;break;}
            }
        } else if (action==CHEESE_QUOTE) {
            approval=selection.approval(response);
            if (approval==null) {fail(tr("cheese_changed"));return;}
            estimate=response.getString("Estimate");
        } else {
            if (!selection.accepted(response)) {fail(tr("cheese_changed"));return;}
            tracking=response.getUUID("Order");
            status=response.getString("Status");
        }
        waiting=null;ticks=0;seen=response;
        buttons();
    }

    private CheesePage.Barrel barrel() {
        return list==null || tracking!=null || list.active() || list.barrels().isEmpty()?null:list.barrels().get(index);
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (approval!=null) {
            button(12,200,133,tr("keeper_edit"),this::refresh);
            button(150,200,150,tr("confirm"),this::sign);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (problem==null && list!=null) {
            button(12,200,68,tr("milk_run"),()->open(false));
            button(84,200,52,tr("cellar_open"),()->open(true));
        }
        var row=barrel();
        if (problem!=null || row==null) return;
        if (index>0) button(12,68,74,tr("device_previous"),()->{index--;buttons();});
        if (index+1<list.barrels().size()) button(226,68,74,tr("device_next"),()->{index++;buttons();});
        if (row.ready()) button(140,200,160,tr(row.wheel()?"wheel_review":"cheese_review"),this::review);
    }

    private void wrap(GuiGraphics g,Component text,int top,int lines,int color,int mx,int my) {
        var parts=font.split(text,286);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+13,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+10 && mx<=x+302 && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+65,x+305,y+195,approval==null?0xffdac79e:0xffffe8ba);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        wrap(g,tr("keeper_target",work.toShortString()),33,1,INK,mx,my);
        if (!name.isBlank()) wrap(g,tr("keeper_name",name),45,2,INK,mx,my);
        var row=barrel();
        if (problem!=null) wrap(g,problem,75,11,RED,mx,my);
        else if (waiting!=null && tracking==null) wrap(g,tr("waiting"),75,2,INK,mx,my);
        else if (tracking!=null) {
            wrap(g,Component.literal(status),76,8,INK,mx,my);
            wrap(g,tr("cheese_tracking"),163,3,GREEN,mx,my);
        } else if (approval!=null) {
            wrap(g,tr("cheese_point",selection.quote().last().toShortString()),72,1,INK,mx,my);
            wrap(g,Component.literal(estimate),87,10,INK,mx,my);
        } else if (row==null) {
            wrap(g,Component.literal(status),74,4,GREEN,mx,my);
            wrap(g,tr("cheese_none"),119,7,INK,mx,my);
        } else {
            var label=tr("cheese_barrel",index+1,list.barrels().size());
            g.drawString(font,label,x+156-font.width(label)/2,y+73,INK,false);
            wrap(g,tr("cheese_point",row.pos().toShortString()),92,1,INK,mx,my);
            wrap(g,row.ready()?tr(row.wheel()?"wheel_ready":"cheese_ready"):Component.literal(row.reason()),106,4,row.ready()?GREEN:RED,mx,my);
            if (!status.isBlank()) wrap(g,Component.literal(status),152,4,INK,mx,my);
            else wrap(g,tr("cheese_hint"),152,4,INK,mx,my);
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
