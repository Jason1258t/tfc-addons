package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.*;

/** The confirmation page always shows the fresh quote returned by the server, including its exact total. */
final class KitchenOrderScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final KitchenScreen parent;
    private final BlockPos store,pot;
    private CompoundTag seen,list,review;
    private LandBook.Request waiting;
    private int x,y,index,count=1,ticks;
    private Component problem;
    private boolean cancelling;

    KitchenOrderScreen(KitchenScreen parent,BlockPos store,BlockPos pot) {
        super(tr("farm_title"));
        this.parent=parent;
        this.store=store;
        this.pot=pot;
    }
    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override protected void init() {
        x=(width-304)/2;y=(height-220)/2;
        if (waiting==null) send(FARM_LIST);
        else buttons();
    }

    private int size() {return list==null?0:list.getList("Offers",Tag.TAG_COMPOUND).size();}
    private CompoundTag row() {return list.getList("Offers",Tag.TAG_COMPOUND).getCompound(index);}

    private void send(LandBook.Action action) {
        if (waiting!=null) return;
        if (action!=FARM_LIST && getMenu().landPage()!=seen) {fail(tr("farm_changed"));return;}
        var id=action==FARM_LIST?LandBook.NONE:action==FARM_CANCEL?list.getUUID("Order"):row().getUUID("Lot");
        waiting=new LandBook.Request(getMenu().containerId,action,store,store,pot,id,
                action==FARM_BUY?review.getLong("Signature"):0,action==FARM_LIST || action==FARM_CANCEL?0:count);
        ticks=0;problem=null;review=null;cancelling=false;
        seen=getMenu().landPage();
        PacketDistributor.sendToServer(waiting);
        buttons();
    }
    private void fail(Component message) {
        waiting=null;review=null;list=null;problem=message;cancelling=false;buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (waiting==null) return;
        var reply=getMenu().landPage();
        if (reply==null || reply==seen || !waiting.action().name().equals(reply.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        seen=reply;
        if (!reply.getBoolean("Success")) {fail(Component.literal(reply.getString("Error")));return;}
        if (store.asLong()!=reply.getLong("Store") || pot.asLong()!=reply.getLong("Pot")) {fail(tr("farm_changed"));return;}
        var action=waiting.action();
        waiting=null;
        if (action==FARM_LIST) {
            list=reply;index=0;count=1;
        } else if (action==FARM_QUOTE) {
            var expected=row().copy();
            expected.remove("Available");
            expected.putInt("Count",count);
            if (reply.getLong("Signature")==0 || !reply.getCompound("Quote").equals(expected)) {
                fail(tr("farm_changed"));return;
            }
            review=reply;
        } else {send(FARM_LIST);return;}
        buttons();
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,48,tr("back"),this::onClose);
        if (waiting!=null) return;
        button(236,6,61,tr("refresh"),()->send(FARM_LIST));
        if (!cancelling && review==null)
            button(230,33,62,tr("target_open"),()->minecraft.setScreen(new KitchenTargetScreen(this,store,pot)));
        if (problem!=null || list==null) return;
        if (cancelling || review!=null) {
            button(12,191,90,tr("advance_edit"),()->send(FARM_LIST));
            button(107,191,185,cancelling?tr("farm_release"):tr("farm_sign"),()->send(cancelling?FARM_CANCEL:FARM_BUY));
        } else if (list.hasUUID("Order")) {
            if (list.getBoolean("Cancellable")) button(12,191,280,tr("farm_cancel"),()->{cancelling=true;buttons();});
        } else if (size()>0) {
            if (index>0) button(12,73,28,Component.literal("←"),()->{index--;count=1;buttons();});
            if (index+1<size()) button(264,73,28,Component.literal("→"),()->{index++;count=1;buttons();});
            if (count>1) button(12,118,36,Component.literal("−1"),()->{count--;buttons();});
            if (count<row().getInt("Available")) button(256,118,36,Component.literal("+1"),()->{count++;buttons();});
            button(12,191,280,tr("farm_quote"),()->send(FARM_QUOTE));
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+306,y+222,0xff412c21);
        g.fill(x,y,x+304,y+220,0xffeadbb5);
        g.fill(x+2,y+2,x+302,y+27,0xff394638);
        g.fill(x+6,y+31,x+298,y+68,0xffdac79e);
    }
    private void wrap(GuiGraphics g,Component text,int start,int max,int color) {
        wrap(g,text,start,max,color,280);
    }
    private void wrap(GuiGraphics g,Component text,int start,int max,int color,int width) {
        var lines=font.split(text,width);
        for (int i=0;i<Math.min(lines.size(),max);i++) g.drawString(font,lines.get(i),x+12,y+start+10*i,color,false);
    }
    private void center(GuiGraphics g,Component text,int top) {
        g.drawString(font,text,x+152-font.width(text)/2,y+top,GREEN,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+152,y+11,0xffffe8ba);
        wrap(g,tr("farm_till",store.toShortString()),35,2,INK,212);
        if (waiting!=null || problem!=null) {
            wrap(g,problem==null?tr("waiting"):problem,79,11,problem==null?INK:RED);return;
        }
        String status=list.getString("Status");
        if (list.hasUUID("Order") || size()==0) {
            wrap(g,Component.literal(status),76,5,GREEN);
            if (cancelling) wrap(g,tr("farm_recall"),136,5,RED);
            else if (!list.hasUUID("Order")) wrap(g,list.getBoolean("FarmerAway")?tr("farm_away"):tr("farm_empty"),131,7,INK);
            return;
        }
        if (!status.isBlank()) g.drawString(font,font.plainSubstrByWidth(status,277),x+12,y+55,GREEN,false);
        var q=review==null?row():review.getCompound("Quote");
        var crop=q.getString("Item").equals("tfc:food/carrot")?tr("farm_carrot"):tr("farm_cabbage");
        center(g,tr("farm_line",index+1,size(),crop,row().getInt("Available")),78);
        wrap(g,tr("farm_source",BlockPos.of(q.getLong("Work")).toShortString()),94,2,INK);
        long price=q.getLong("Unit");
        center(g,tr("farm_total",count,price,price*count),123);
        wrap(g,review==null?tr("farm_info"):tr("farm_reason"),143,4,INK);
    }
}
