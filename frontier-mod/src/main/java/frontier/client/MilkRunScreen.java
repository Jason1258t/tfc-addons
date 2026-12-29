package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.List;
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

/** The only automatic request is a status read. Both signature and recall require explicit confirmation. */
final class MilkRunScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private static final int[] BATCH={2000,4000},BULK={10000,20000,30000};
    private final CheeseScreen parent;
    private final UUID worker;
    private final String name;
    private int x,y,source,receiver,amount=2000,ticks;
    private boolean cart,started,showParking;
    private CompoundTag seen;
    private MilkRunPage list;
    private UUID tracking,parking;
    private Request waiting,quote,approval;
    private Component problem,tooltip;
    private String estimate="";

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    MilkRunScreen(CheeseScreen parent,UUID worker,String name) {
        super(tr("milk_run"));
        this.parent=parent;
        this.worker=worker;
        this.name=name;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (showParking) {showParking=false;buttons();}
        else if (approval!=null) refresh();
        else parent.resumeMilk();
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    private void refresh() {
        showParking=false;
        send(LandBook.milkList(getMenu().containerId,getMenu().corePos(),worker));
    }
    private Request selection() {
        return list.quote(getMenu().containerId,getMenu().corePos(),source,receiver,amount,cart);
    }
    private void review() {
        quote=selection();
        var rack=list.parking(source);
        parking=cart && rack!=null?rack.id():null;
        send(quote);
    }
    private void reuse() {
        var next=list.repeat(source,amount);
        if (next==null || getMenu().landPage()!=seen) {fail(tr("milk_changed"));return;}
        receiver=next.receiver();
        amount=next.amount();
        cart=true;
        showParking=false;
        buttons();
    }
    private Request recall() {
        return LandBook.milkCancel(getMenu().containerId,getMenu().corePos(),worker,seen);
    }
    private void confirm() {
        if (approval==null || !approval.equals(approval.action()==MILK_CANCEL?recall():LandBook.milkApproval(quote,seen,parking))
                || approval.action()==MILK_ASSIGN && !estimate.equals(seen.getString("Estimate"))) {
            fail(tr("milk_changed"));return;
        }
        send(approval);
    }
    private void send(Request q) {
        if (waiting!=null) return;
        if (q==null || q.action()!=MILK_LIST && getMenu().landPage()!=seen) {fail(tr("milk_changed"));return;}
        seen=getMenu().landPage();
        problem=null;approval=null;ticks=0;waiting=q;
        PacketDistributor.sendToServer(q);
        buttons();
    }
    private void fail(Component message) {
        problem=message;
        showParking=false;
        waiting=approval=null;
        tracking=null;
        buttons();
    }
    private static int retain(List<MilkRunPage.Point> before,int index,List<MilkRunPage.Point> after) {
        if (index<before.size()) for (int i=0;i<after.size();i++)
            if (before.get(index).pos().equals(after.get(i).pos())) return i;
        return 0;
    }
    private void receive(MilkRunPage fresh) {
        if (list!=null) {
            source=retain(list.sources(),source,fresh.sources());
            receiver=retain(list.receivers(),receiver,fresh.receivers());
        }
        list=fresh;
        tracking=fresh.active()?fresh.order():null;
        if (fresh.active()) return;
        if (!list.sources().isEmpty() && !list.receivers().isEmpty()
                && list.sources().get(source).pos().equals(list.receivers().get(receiver).pos())) {
            if (list.receivers().size()>1) receiver=(receiver+1)%list.receivers().size();
            else if (list.sources().size()>1 && list.parking(source)==null) source=(source+1)%list.sources().size();
        }
        adjustAmount();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var p=getMenu().landPage();
        if (waiting==null) {
            if (problem==null && seen!=p) {fail(tr("milk_changed"));return;}
            if (tracking!=null && approval==null && ++ticks>=60) refresh();
            return;
        }
        var action=waiting.action();
        if (p==null || p==seen || !action.name().equals(p.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!p.getBoolean("Success") || p.contains("Error")) {
            String reason=p.getString("Error");
            fail(reason.isBlank()?tr("milk_changed"):Component.literal(reason));
            return;
        }
        if (tracking!=null && (parking==null?p.contains("Parking"):!p.hasUUID("Parking") || !parking.equals(p.getUUID("Parking")))) {
            fail(tr("milk_changed"));return;
        }
        if (action==MILK_LIST) {
            var fresh=MilkRunPage.read(getMenu().corePos(),worker,tracking,p);
            if (fresh==null) {fail(tr("milk_changed"));return;}
            parking=p.hasUUID("Parking")?p.getUUID("Parking"):null;
            receive(fresh);
        } else if (action==MILK_QUOTE) {
            approval=LandBook.milkApproval(quote,p,parking);
            if (approval==null) {fail(tr("milk_changed"));return;}
            estimate=p.getString("Estimate");
        } else if (action==MILK_ASSIGN) {
            if (!LandBook.milkResult(quote,p,true,parking)) {fail(tr("milk_changed"));return;}
            tracking=p.getUUID("Order");
        } else if (!LandBook.milkCancelled(waiting,worker,p)) {fail(tr("milk_changed"));return;}
        seen=p;waiting=null;ticks=0;
        buttons();
    }

    private boolean bulk() {return !list.receivers().isEmpty() && list.receivers().get(receiver).vat();}
    private void adjustAmount() {
        if (bulk()!=(amount>=10000)) amount=bulk()?10000:2000;
    }
    private Button button(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void move(boolean from,int by) {
        if (from) source=Math.floorMod(source+by,list.sources().size());
        else receiver=Math.floorMod(receiver+by,list.receivers().size());
        adjustAmount();
        buttons();
    }
    private void arrows(int top,boolean from,int count) {
        if (count<2) return;
        button(10,top,21,Component.literal("←"),()->move(from,-1));
        button(281,top,21,Component.literal("→"),()->move(from,1));
    }
    private Component choice(boolean selected,Component caption) {
        return selected?Component.literal("[ ").append(caption).append(" ]"):caption;
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (approval!=null) {
            button(10,202,139,tr("keeper_edit"),this::refresh);
            button(155,202,147,tr("confirm"),this::confirm);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (problem!=null || tracking!=null) {
            button(10,202,139,tr("cheese_open"),parent::resumeMilk);
            if (tracking!=null && recall()!=null) button(155,202,147,tr("milk_cancel"),()->{
                approval=recall();
                if (approval==null || seen!=getMenu().landPage()) fail(tr("milk_changed"));
                else buttons();
            });
            return;
        }
        boolean parked=list.parking(source)!=null;
        if (showParking) {
            button(10,202,292,tr("milk_reuse"),this::reuse).active=list.repeat(source,amount)!=null;
            return;
        }
        if (parked) button(10,202,132,tr("milk_parking"),()->{showParking=true;buttons();});
        arrows(60,true,list.sources().size());
        arrows(94,false,list.receivers().size());
        if (list.sources().isEmpty() || list.receivers().isEmpty()) return;
        int[] options=bulk()?BULK:BATCH;
        int span=294/options.length;
        for (int i=0;i<options.length;i++) {
            int value=options[i];
            button(10+i*span,119,span-2,choice(value==amount,tr("milk_buckets",value/1000)),()->{
                amount=value;
                if (amount>10000) cart=true;
                buttons();
            }).active=value!=amount;
        }
        button(10,142,145,choice(!cart,tr("milk_foot")),()->{cart=false;buttons();}).active=cart && amount<=10000;
        button(157,142,145,choice(cart,tr("milk_cart")),()->{cart=true;buttons();}).active=!cart;
        button(parked?146:10,202,parked?156:292,tr("milk_review"),this::review).active=selection()!=null;
    }

    private void wrap(GuiGraphics g,Component text,int left,int top,int width,int lines,int color,int mx,int my) {
        var parts=font.split(text,width);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+left,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+left && mx<=x+left+width && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    private void point(GuiGraphics g,boolean from,int top,int mx,int my) {
        var options=from?list.sources():list.receivers();
        int n=from?source:receiver;
        if (options.isEmpty()) {
            wrap(g,from?tr("milk_no_source"):tr("milk_no_receiver"),12,top,288,3,RED,mx,my);
            return;
        }
        var p=options.get(n);
        var label=from?tr("milk_source"):p.vat()?tr("milk_vat"):tr("milk_barrel");
        wrap(g,tr("milk_point",label,n+1,options.size(),p.pos().toShortString()),36,top,240,1,INK,mx,my);
        wrap(g,tr("dairy_milk",p.milk(),p.capacity()),36,top+11,240,1,GREEN,mx,my);
        if (p.parking()!=null) wrap(g,tr("milk_parked",p.parking().count()),36,top+22,240,1,INK,mx,my);
    }
    private void parkingCard(GuiGraphics g,int mx,int my) {
        var p=list.sources().get(source);
        var rack=p.parking();
        wrap(g,tr("milk_park_tap",name,p.pos().toShortString(),rack.count(),rack.destination().toShortString()),
                13,38,286,5,INK,mx,my);
        wrap(g,tr("milk_unload"),13,92,286,6,INK,mx,my);
        boolean offered=list.repeat(source,amount)!=null;
        wrap(g,offered?tr("milk_use_cart"):tr("milk_park_missing"),13,154,286,4,offered?GREEN:RED,mx,my);
    }
    private Component issue() {
        var a=list.sources().get(source);
        var b=list.receivers().get(receiver);
        if (a.pos().equals(b.pos())) return tr("milk_same");
        if (cart && a.parking()!=null && !a.parking().matches(b,amount)) return tr("milk_park_wrong");
        if (a.milk()<amount) return tr("milk_short",amount-a.milk());
        if (!b.vat() && b.milk()!=0) return tr("milk_empty");
        return tr("milk_room",b.capacity()-b.milk());
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+32,x+305,y+196,approval==null?0xffdac79e:0xffffe8ba);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        if (problem!=null) wrap(g,problem,13,44,286,14,RED,mx,my);
        else if (waiting!=null && tracking==null) wrap(g,tr("waiting"),13,45,286,2,INK,mx,my);
        else if (showParking) parkingCard(g,mx,my);
        else if (approval!=null || tracking!=null) {
            boolean stop=approval!=null && approval.action()==MILK_CANCEL;
            var route=tr("milk_route",name,seen.getInt("Amount")/1000,seen.getBoolean("Cart")?tr("milk_cart"):tr("milk_foot"),
                    BlockPos.of(seen.getLong("Source")).toShortString(),BlockPos.of(seen.getLong("Receiver")).toShortString());
            wrap(g,route,13,38,286,4,INK,mx,my);
            if (stop) wrap(g,tr("milk_cancel_hint"),13,84,286,10,RED,mx,my);
            else if (approval!=null) wrap(g,Component.literal(estimate),13,84,286,11,INK,mx,my);
            else {
                wrap(g,Component.literal(seen.getString("Status")),13,84,286,8,GREEN,mx,my);
                wrap(g,tr("cheese_tracking"),13,164,286,3,INK,mx,my);
            }
        } else {
            wrap(g,list.status().isBlank()?tr("keeper_name",name):Component.literal(list.status()),13,36,286,2,INK,mx,my);
            point(g,true,58,mx,my);
            point(g,false,93,mx,my);
            if (list.sources().isEmpty() || list.receivers().isEmpty())
                wrap(g,tr("milk_setup"),13,129,286,6,INK,mx,my);
            else {
                boolean ready=selection()!=null;
                var mode=cart?tr("milk_horse"):tr("milk_walk");
                var hint=!ready?issue():cart && list.parking(source)!=null?tr("milk_use_cart")
                        :amount<=10000?tr("milk_one",mode)
                        :tr("milk_supplies",amount==20000?"5, 6":"5, 6, 7",mode);
                wrap(g,hint,13,165,286,3,ready?INK:RED,mx,my);
            }
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
