package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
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

/** Keep the original map point for reinspection, even when it is on the canopy roof. */
final class WarehouseSupplyScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final LandBookScreen parent;
    private final BlockPos center,selected;
    private final UUID parcel;
    private WarehouseSupplyView view;
    private CompoundTag seen;
    private LandBook.Request waiting;
    private int x,y,ticks,confirm=-1;
    private Component notice,tooltip;
    private boolean failed;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    WarehouseSupplyScreen(LandBookScreen parent,BlockPos center,BlockPos selected,CompoundTag page) {
        super(tr("supply_bins"));
        this.parent=parent;
        this.center=center;
        this.selected=selected;
        seen=page;
        view=WarehouseSupplyView.read(page);
        parcel=view==null?LandBook.NONE:view.parcel();
        if (view==null || page.contains("Error")) failure(page);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        parent.resumeSupply();
        minecraft.setScreen(parent);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        confirm=-1;
        if (waiting==null && (seen==null || seen!=getMenu().landPage())) inspect();
        else buttons();
    }
    private void failure(CompoundTag page) {
        failed=true;
        notice=page.getString("Error").isBlank()?tr("supply_changed"):Component.literal(page.getString("Error"));
    }
    private void inspect() {
        send(WarehouseSupplyView.inspect(getMenu().containerId,center,selected));
    }
    void resumeDelivery() {
        // Staffing, delivery and permission offers have different lifetimes. Reinspect the original map point.
        view=null;seen=null;notice=null;failed=false;
        minecraft.setScreen(this);
    }
    private void details(int index,boolean keeper) {
        if (waiting!=null || confirm>=0 || view==null || !view.bins().get(index).enabled()) return;
        var latest=getMenu().landPage();
        if (seen!=latest || !view.equals(WarehouseSupplyView.read(latest))) {
            failed=true;notice=tr("supply_changed");inspect();return;
        }
        var target=view.bins().get(index).pos();
        minecraft.setScreen(keeper?new KeeperScreen(this,center,parcel,index+1,target)
                :new DeliveryScreen(this,center,parcel,index+1,target));
    }
    private void submit() {
        if (waiting!=null || view==null || confirm<0) return;
        var latest=getMenu().landPage();
        var request=view.change(getMenu().containerId,center,confirm,latest);
        if (latest!=seen || request==null) {
            failed=true;notice=tr("supply_changed");inspect();return;
        }
        send(request);
    }
    private void send(LandBook.Request request) {
        if (waiting!=null) return;
        seen=getMenu().landPage();
        ticks=0;confirm=-1;waiting=request;
        PacketDistributor.sendToServer(request);
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var page=getMenu().landPage();
        if (waiting==null) {
            if (page!=seen) {failed=true;notice=tr("supply_changed");inspect();}
            return;
        }
        if (page==null || page==seen || !(waiting.action().name().equals(page.getString("Action"))
                || INSPECT.name().equals(page.getString("Action")))) {
            if (++ticks>=100) {
                waiting=null;view=null;seen=page;
                failed=true;notice=tr("timeout");buttons();
            }
            return;
        }
        var sent=waiting;
        waiting=null;seen=page;
        view=WarehouseSupplyView.read(page);
        if (view!=null && !parcel.equals(view.parcel())) view=null;
        if (page.contains("Error") || !page.getBoolean("Success") || view==null) {
            failure(page);
            if (sent.action()!=INSPECT) {inspect();return;}
        } else if (sent.action()!=INSPECT) {
            var bin=view.bins().get(sent.choice());
            if (!bin.pos().equals(sent.first()) || bin.enabled()!=(sent.action()==CONNECT_BIN)) {
                failed=true;notice=tr("supply_changed");inspect();return;
            }
            failed=false;
            notice=bin.enabled()?tr("supply_connected",sent.choice()+1):tr("supply_disconnected",sent.choice()+1);
        }
        buttons();
    }

    private Button button(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        button(245,6,60,tr("refresh"),()->{notice=null;failed=false;inspect();});
        if (view==null) return;
        for (int i=0;i<2;i++) {
            int index=i;
            var caption=view.bins().get(i).enabled()?tr("supply_disconnect",i+1):tr("supply_connect",i+1);
            button(196,59+i*59,103,caption,()->{
                confirm=index;notice=null;failed=false;buttons();
            }).active=confirm<0 && view.allowed(i);
            // A busy chest may not be disconnected, but its keeper and delivery must still be visible.
            if (confirm<0) {
                boolean enabled=view.bins().get(i).enabled();
                button(196,81+i*59,103,tr("keeper_button"),()->details(index,true)).active=enabled;
                button(12+i*146,200,142,tr("delivery_bin",i+1),()->details(index,false)).active=enabled;
            }
        }
        if (confirm>=0) {
            button(12,200,112,tr("supply_cancel"),()->{confirm=-1;buttons();});
            button(128,200,172,tr("confirm"),this::submit);
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        if (view!=null && waiting==null) for (int i=0;i<2;i++) {
            int top=y+54+i*59;
            g.fill(x+7,top,x+305,top+55,i==confirm?0xffffe8ba:0xffdac79e);
        }
    }
    private void wrap(GuiGraphics g,Component text,int at,int limit,int color,int mx,int my) {
        wrap(g,text,at,limit,color,mx,my,286);
    }
    private void wrap(GuiGraphics g,Component text,int at,int limit,int color,int mx,int my,int pixels) {
        var lines=font.split(text,pixels);
        for (int i=0;i<Math.min(lines.size(),limit);i++)
            g.drawString(font,lines.get(i),x+13,y+at+i*10,color,false);
        if (lines.size()>limit && mx>=x+10 && mx<=x+13+pixels && my>=y+at && my<y+at+limit*10)
            tooltip=text;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        tooltip=null;
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        wrap(g,tr("supply_scope"),32,2,INK,mx,my);
        if (waiting!=null) {wrap(g,tr("waiting"),96,2,INK,mx,my);return;}
        if (view!=null) for (int i=0;i<2;i++) {
            var bin=view.bins().get(i);
            int top=60+i*59;
            g.drawString(font,tr("supply_bin",i+1,bin.enabled()?tr("supply_on"):tr("supply_off")),
                    x+13,y+top,bin.enabled()?GREEN:INK,false);
            g.drawString(font,bin.pos().toShortString(),x+13,y+top+12,INK,false);
            if (!bin.reason().isBlank() || !view.allowed(i))
                wrap(g,bin.reason().isBlank()?tr("supply_locked"):Component.literal(bin.reason()),top+25,2,
                        view.allowed(i)?INK:RED,mx,my,177);
        }
        if (confirm>=0) {
            var bin=view.bins().get(confirm);
            var prompt=bin.enabled()?tr("supply_stop",confirm+1,bin.pos().toShortString())
                    :tr("supply_start",confirm+1,bin.pos().toShortString());
            wrap(g,prompt,176,2,INK,mx,my);
        } else if (notice!=null) wrap(g,notice,view==null?72:177,view==null?12:2,failed?RED:GREEN,mx,my);
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
