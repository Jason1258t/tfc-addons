package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook.Request;
import frontier.client.PortionPage.Counter;
import frontier.client.PortionPage.Kind;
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

/** The cellar can accept requests before the first wheel. Only signing changes the queue. */
final class PortionScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final CellarScreen parent;
    private final UUID worker;
    private final BlockPos work;
    private final String name;
    private int x,y,ticks,amount,index;
    private boolean started,signed;
    private Kind kind=Kind.KITCHEN;
    private PortionPage page;
    private PortionPage.Selection selection;
    private PortionPage.Offer offer;
    private Request waiting;
    private Component problem,tooltip;
    private CompoundTag seen;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    PortionScreen(CellarScreen parent,UUID worker,BlockPos work,String name) {
        super(tr("portions"));
        this.parent=parent;
        this.worker=worker;
        this.work=work;
        this.name=name;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (offer!=null && waiting==null) refresh();
        else parent.resume();
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    private Counter counter() {
        if (kind!=Kind.KITCHEN) return null;
        if (page.kitchen()>0) return page.destination();
        return page.counters().isEmpty()?null:page.counters().get(index);
    }
    private void choose(Kind next) {
        kind=next;
        amount=page.pending(kind)>0?0:kind==Kind.STOCK?page.goal():1;
        signed=false;
        buttons();
    }
    private void cycle(int by) {
        index=Math.floorMod(index+by,page.counters().size());
        signed=false;
        buttons();
    }
    private PortionPage.Selection draft() {
        return page.select(getMenu().containerId,getMenu().corePos(),kind,amount,counter());
    }
    private void review() {
        selection=draft();
        if (selection!=null) send(selection.quote());
    }
    private void sign() {
        if (offer==null || !offer.equals(selection.review(seen))) {fail(tr("portions_changed"));return;}
        send(offer.confirm());
    }
    private void refresh() {
        offer=null;
        send(PortionPage.list(getMenu().containerId,getMenu().corePos(),work));
    }
    private void send(Request q) {
        if (waiting!=null) return;
        if (q.action()!=CHEESE_LIST && getMenu().landPage()!=seen) {fail(tr("portions_changed"));return;}
        seen=getMenu().landPage();
        problem=null;waiting=q;ticks=0;signed=false;
        PacketDistributor.sendToServer(q);
        buttons();
    }
    private void fail(Component message) {
        waiting=null;offer=null;problem=message;
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var p=getMenu().landPage();
        if (waiting==null) {
            if (problem==null && seen!=p) fail(tr("portions_changed"));
            return;
        }
        if (p==null || p==seen || !waiting.action().name().equals(p.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!p.getBoolean("Success") || p.contains("Error")) {
            fail(p.getString("Error").isBlank()?tr("portions_changed"):Component.literal(p.getString("Error")));
            return;
        }
        if (waiting.action()==CHEESE_QUOTE) {
            offer=selection.review(p);
            if (offer==null) {fail(tr("portions_changed"));return;}
        } else {
            var fresh=waiting.action()==CHEESE_LIST?PortionPage.read(worker,work,p):offer.receipt(p);
            if (fresh==null) {fail(tr("portions_changed"));return;}
            var previous=page==null?null:counter();
            index=previous==null?0:Math.max(0,fresh.counters().indexOf(previous));
            page=fresh;
            offer=null;
            amount=page.pending(kind)>0?0:kind==Kind.STOCK?page.goal():1;
            signed=waiting.action()==CHEESE_ASSIGN;
        }
        waiting=null;seen=p;
        buttons();
    }

    private Button button(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private Component label(Kind tab) {
        return switch (tab) {
            case KITCHEN -> tr("portions_kitchen");
            case PERSONAL -> tr("portions_personal");
            case STOCK -> tr("portions_stock");
        };
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (offer!=null) {
            button(12,202,134,tr("keeper_edit"),this::refresh);
            button(150,202,150,tr("confirm"),this::sign);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (problem!=null) return;
        for (var tab:Kind.values()) {
            var text=label(tab);
            if (tab==kind) text=Component.literal("[ ").append(text).append(" ]");
            button(10+98*tab.ordinal(),92,96,text,()->choose(tab)).active=kind!=tab;
        }
        boolean cancel=page.pending(kind)>0;
        if (kind==Kind.KITCHEN) {
            if (counter()==null) return;
            if (!cancel && page.counters().size()>1) {
                button(10,114,22,Component.literal("←"),()->cycle(-1));
                button(280,114,22,Component.literal("→"),()->cycle(1));
            }
        }
        if (!cancel) {
            button(10,136,35,Component.literal("−"),()->{amount--;signed=false;buttons();})
                    .active=amount>(kind==Kind.STOCK?0:1);
            button(267,136,35,Component.literal("+"),()->{amount++;signed=false;buttons();}).active=amount<4;
        }
        button(12,202,288,cancel?tr("portions_cancel"):tr("portions_review"),this::review).active=draft()!=null;
    }

    private void wrap(GuiGraphics g,Component text,int left,int top,int width,int lines,int color,int mx,int my) {
        var parts=font.split(text,width);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+left,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+left && mx<=x+left+width && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    private Component destination() {
        return switch (kind) {
            case STOCK -> tr("portions_stock_slots");
            case PERSONAL -> tr("portions_personal_slots");
            case KITCHEN -> page.kitchen()>0?tr("portions_fixed",counter().store().toShortString())
                    :tr("portions_choose",index+1,page.counters().size(),counter().store().toShortString());
        };
    }
    private Component count() {
        if (page.pending(kind)>0) return tr("portions_left",page.pending(kind));
        if (kind==Kind.STOCK) return amount==0?tr("portions_off"):tr("portions_goal",amount);
        return tr("portions_count",amount);
    }
    private void reviewPanel(GuiGraphics g,int mx,int my) {
        wrap(g,tr("keeper_name",name),13,38,286,1,INK,mx,my);
        wrap(g,tr("keeper_target",work.toShortString()),13,50,286,1,INK,mx,my);
        var action=page.pending(kind)>0?tr("portions_cancel_count",page.pending(kind)):count();
        wrap(g,tr("portions_action",label(kind),action),13,66,286,2,GREEN,mx,my);
        wrap(g,destination(),13,88,286,1,INK,mx,my);
        wrap(g,Component.literal(offer.estimate()),13,103,286,9,INK,mx,my);
    }
    private void overview(GuiGraphics g,int mx,int my) {
        wrap(g,tr("portions_balance",page.stock(),page.goal(),page.remaining()),13,35,286,1,INK,mx,my);
        wrap(g,tr("portions_orders",page.kitchen(),page.personal()),13,47,286,1,INK,mx,my);
        var status=signed?tr("portions_saved",page.status()):Component.literal(page.status());
        wrap(g,status,13,59,286,3,GREEN,mx,my);
        if (kind==Kind.KITCHEN && counter()==null) {
            wrap(g,tr("portions_missing"),13,118,286,4,RED,mx,my);
        } else {
            wrap(g,destination(),36,118,240,1,INK,mx,my);
            wrap(g,count(),54,141,204,1,INK,mx,my);
        }
        var hint=page.pending(kind)==0?tr("portions_hint")
                :kind==Kind.KITCHEN?tr("portions_return"):tr("portions_cancel_hint");
        wrap(g,hint,13,161,286,4,INK,mx,my);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+32,x+305,y+199,offer==null?0xffdac79e:0xffffe8ba);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        if (problem!=null) wrap(g,problem,13,42,286,14,RED,mx,my);
        else if (waiting!=null) wrap(g,tr("waiting"),13,42,286,2,INK,mx,my);
        else if (offer!=null) reviewPanel(g,mx,my);
        else overview(g,mx,my);
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
