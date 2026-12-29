package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.*;

/** A manual cellar inspection. The position and the actual wheel must both survive confirmation. */
final class CellarScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private static final String[] AXES={"X","Y","Z"};
    private final CheeseScreen parent;
    private final UUID worker;
    private final String name;
    private final BlockPos work,hint;
    private final String[] xyz=new String[3];
    private int x,y,ticks;
    private boolean started;
    private Request waiting,quote;
    private CellarPage page;
    private CellarPage.Offer offer;
    private UUID cleared;
    private Component problem,tooltip;
    private CompoundTag seen;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    CellarScreen(CheeseScreen parent,UUID worker,String name,BlockPos work,BlockPos hint) {
        super(tr("cellar_open"));
        this.parent=parent;
        this.worker=worker;
        this.name=name;
        this.work=work;
        this.hint=hint;
        resetPoint();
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

    void resume() {
        started=false;
        minecraft.setScreen(this);
    }

    private void resetPoint() {
        var p=hint!=null?hint:work.below();
        xyz[0]=Integer.toString(p.getX());
        xyz[1]=Integer.toString(p.getY());
        xyz[2]=Integer.toString(p.getZ());
    }
    private BlockPos floor() {
        var p=CellarPage.position(xyz[0],xyz[1],xyz[2]);
        return p!=null && minecraft.level!=null && minecraft.level.isInWorldBounds(p)
                && minecraft.level.isInWorldBounds(p.above())?p:null;
    }
    private boolean selectable() {
        var p=floor();
        return p!=null && !p.equals(work) && !p.above().equals(work);
    }
    private void refresh() {
        offer=null;
        send(CellarPage.list(getMenu().containerId,getMenu().corePos(),work));
    }
    private void review() {
        if (!selectable()) return;
        quote=page.quote(getMenu().containerId,getMenu().corePos(),floor());
        send(quote);
    }
    private void reviewLoss() {
        quote=page.lossQuote(getMenu().containerId,getMenu().corePos());
        send(quote);
    }
    private CellarPage.Offer bill(CompoundTag p) {
        return page.lost()?page.reviewLoss(quote,p):CellarPage.review(quote,p);
    }
    private void sign() {
        if (offer==null || !offer.equals(bill(seen))) {fail(tr("cellar_changed"));return;}
        send(offer.confirm());
    }
    private void send(Request q) {
        if (waiting!=null) return;
        if (q==null || q.action()!=CHEESE_LIST && seen!=getMenu().landPage()) {fail(tr("cellar_changed"));return;}
        seen=getMenu().landPage();
        if (q.action()!=CHEESE_LIST) cleared=null;
        problem=null;ticks=0;waiting=q;
        PacketDistributor.sendToServer(q);
        buttons();
    }
    private void fail(Component message) {
        waiting=null;offer=null;page=null;problem=message;
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var p=getMenu().landPage();
        if (waiting==null) {
            if (problem==null && p!=seen) fail(tr("cellar_changed"));
            return;
        }
        if (p==null || p==seen || !waiting.action().name().equals(p.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!p.getBoolean("Success") || p.contains("Error")) {
            fail(p.getString("Error").isBlank()?tr("cellar_changed"):Component.literal(p.getString("Error")));
            return;
        }
        if (waiting.action()==CHEESE_LIST) {
            var current=CellarPage.read(worker,work,p);
            if (current==null || !current.follows(page) || cleared!=null && cleared.equals(current.order())) {
                fail(tr("cellar_changed"));return;
            }
            if (current.order()!=null) cleared=null;
            page=current;
        } else if (waiting.action()==CHEESE_QUOTE) {
            offer=bill(p);
            if (offer==null) {fail(tr("cellar_changed"));return;}
        } else if (offer.loss()) {
            if (!offer.cleared(p)) {fail(tr("cellar_changed"));return;}
            cleared=offer.lostOrder();
            page=null;waiting=null;
            refresh();
            return;
        } else {
            page=offer.receipt(p);
            if (page==null) {fail(tr("cellar_changed"));return;}
            offer=null;
        }
        waiting=null;seen=p;
        buttons();
    }
    private Button button(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void axis(int index,Button review) {
        int left=13+index*97;
        var input=new EditBox(font,x+left+14,y+105,76,17,Component.literal(AXES[index]));
        input.setMaxLength(9);
        input.setFilter(value->value.matches("-?[0-9]*"));
        input.setValue(xyz[index]);
        input.setResponder(value->{xyz[index]=value;review.active=selectable();});
        addRenderableWidget(input);
        for (int by:new int[]{-1,1}) button(left+14+(by>0?39:0),125,37,Component.literal(by>0?"+":"−"),()->{
            var value=xyz[index];
            if (!value.isEmpty() && !value.equals("-")) {
                int next=Integer.parseInt(value)+by;
                if (Integer.toString(next).length()<=9) input.setValue(Integer.toString(next));
            }
        });
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        button(61,6,60,tr("portions"),()->minecraft.setScreen(new PortionScreen(this,worker,work,name))).active=waiting==null;
        if (waiting!=null) return;
        if (offer!=null) {
            if (offer.loss()) {
                // A double-click on the review button must not accept an irreversible write.
                button(12,202,134,tr("cellar_loss_sign"),this::sign);
                button(150,202,150,tr("back"),this::refresh);
            } else {
                button(12,202,134,tr("keeper_edit"),this::refresh);
                button(150,202,150,tr("confirm"),this::sign);
            }
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (problem==null && page.lost()) {
            button(12,202,134,tr("cheese_open"),parent::resume);
            button(150,202,150,tr("cellar_loss_review"),this::reviewLoss);
            return;
        }
        if (problem!=null || !page.ready()) {
            button(12,202,288,tr("cheese_open"),parent::resume);
            return;
        }
        button(12,202,108,hint==null?tr("cellar_chest"):tr("cellar_mark"),()->{resetPoint();buttons();});
        var review=button(124,202,176,tr("cellar_review"),this::review);
        review.active=selectable();
        for (int i=0;i<3;i++) axis(i,review);
    }

    private void wrap(GuiGraphics g,Component text,int top,int lines,int color,int mx,int my) {
        var parts=font.split(text,286);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+13,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+10 && mx<=x+302 && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    private void address(GuiGraphics g,BlockPos p,int top,int mx,int my) {
        wrap(g,tr("cellar_floor",p.toShortString()),top,1,INK,mx,my);
        wrap(g,tr("cellar_wheel",p.above().toShortString()),top+11,1,GREEN,mx,my);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+65,x+305,y+196,offer==null?0xffdac79e:0xffffe8ba);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        wrap(g,tr("keeper_target",work.toShortString()),33,1,INK,mx,my);
        if (cleared!=null && waiting==null && problem==null)
            wrap(g,tr("cellar_cleared"),45,2,GREEN,mx,my);
        else wrap(g,tr("keeper_name",name),45,2,INK,mx,my);
        if (problem!=null) wrap(g,problem,74,11,RED,mx,my);
        else if (waiting!=null) wrap(g,tr("waiting"),75,2,INK,mx,my);
        else if (offer!=null) {
            address(g,offer.confirm().last(),72,mx,my);
            if (offer.loss()) {
                wrap(g,tr("cellar_loss_warning",offer.remaining()),98,4,RED,mx,my);
                wrap(g,Component.literal(offer.estimate()),140,5,INK,mx,my);
            } else wrap(g,Component.literal(offer.estimate()),98,9,INK,mx,my);
        } else if (page.order()!=null) {
            address(g,page.floor(),72,mx,my);
            wrap(g,Component.literal(page.status()),98,6,page.lost() || page.phase().equals("HELD")?RED:INK,mx,my);
            if (page.lost()) wrap(g,tr("cellar_lost",page.remaining()),162,3,RED,mx,my);
            else wrap(g,tr("cellar_tracking"),162,3,GREEN,mx,my);
        } else if (!page.ready()) {
            wrap(g,Component.literal(page.status()),74,7,RED,mx,my);
            wrap(g,tr("cellar_stock"),148,4,INK,mx,my);
        } else {
            wrap(g,tr("cellar_hint"),72,3,INK,mx,my);
            for (int i=0;i<3;i++) g.drawString(font,AXES[i],x+15+i*97,y+110,INK,false);
            if (selectable()) address(g,floor(),156,mx,my);
            else wrap(g,floor()==null?tr("cellar_invalid"):tr("cellar_move"),155,4,RED,mx,my);
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
