package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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

/** A signed offer belongs to one reply, one public chest and one source. Never replay a mutation on timeout. */
final class DeliveryScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823,BROWN=0xff684426;
    private final WarehouseSupplyScreen parent;
    private final BlockPos center,target;
    private final UUID parcel;
    private final int bin;
    private List<Row> rows=List.of();
    private CompoundTag seen;
    private LandBook.Action waiting;
    private LandBook.Request confirmation;
    private Component message;
    private boolean started,failed;
    private int x,y,ticks,index,count=1;

    private record Row(BlockPos source,String worker,String item,int max,String phase,int count,String reason,long signature) {
        boolean send() {return signature!=0 && phase.equals("READY") && max>0 && !item.isBlank();}
        boolean cancel() {return signature!=0 && (phase.equals("RESERVED") || phase.equals("CARRYING"));}
        Component state() {
            return switch (phase) {
                case "READY" -> send()?tr("delivery_ready"):tr("delivery_unavailable");
                case "RESERVED" -> tr("delivery_reserved");
                case "CARRYING" -> tr("delivery_carrying");
                case "RETURNING" -> tr("delivery_returning");
                case "HELD" -> tr("delivery_held");
                case "DONE" -> tr("delivery_done");
                case "CANCELLED" -> tr("delivery_cancelled");
                default -> tr("delivery_unavailable");
            };
        }
    }

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    DeliveryScreen(WarehouseSupplyScreen parent,BlockPos center,UUID parcel,int bin,BlockPos target) {
        super(tr("delivery_title",bin));
        this.parent=parent;
        this.center=center;
        this.parcel=parcel;
        this.bin=bin;
        this.target=target;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (confirmation!=null) {confirmation=null;buttons();}
        else parent.resumeDelivery();
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        confirmation=null;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    private LandBook.Request request(LandBook.Action action,long signature,int quantity) {
        return new LandBook.Request(getMenu().containerId,action,center,target,target,parcel,signature,quantity);
    }
    private void refresh() {send(request(DELIVERY_LIST,0,0));}
    private void send(LandBook.Request request) {
        if (waiting!=null) return;
        confirmation=null;message=null;failed=false;
        ticks=0;seen=getMenu().landPage();waiting=request.action();
        PacketDistributor.sendToServer(request);
        buttons();
    }
    private List<Row> read(CompoundTag page) {
        if (!page.hasUUID("Parcel") || !page.getUUID("Parcel").equals(parcel)
                || !page.contains("Pos",Tag.TAG_LONG) || page.getLong("Pos")!=target.asLong()
                || !page.contains("Deliveries",Tag.TAG_LIST)) return null;
        var entries=page.getList("Deliveries",Tag.TAG_COMPOUND);
        var result=new ArrayList<Row>();
        for (var entry:entries) {
            var n=(CompoundTag)entry;
            if (!n.contains("Source",Tag.TAG_LONG) || !n.contains("Worker",Tag.TAG_STRING)
                    || !n.contains("Phase",Tag.TAG_STRING)) return null;
            result.add(new Row(BlockPos.of(n.getLong("Source")),n.getString("Worker"),n.getString("Item"),
                    n.getInt("Max"),n.getString("Phase"),n.getInt("Count"),n.getString("Reason"),
                    n.contains("Signature",Tag.TAG_LONG)?n.getLong("Signature"):0));
        }
        return List.copyOf(result);
    }
    private void invalid(Component error) {
        waiting=null;confirmation=null;rows=List.of();index=0;count=1;
        seen=getMenu().landPage();message=error;failed=true;
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var page=getMenu().landPage();
        if (waiting==null) {
            if (page!=seen) invalid(tr("delivery_changed"));
            return;
        }
        if (page==null || page==seen || !waiting.name().equals(page.getString("Action"))) {
            if (++ticks>=100) invalid(tr("delivery_timeout"));
            return;
        }
        if (!page.getBoolean("Success") || page.contains("Error")) {
            var error=page.getString("Error");
            invalid(error.isBlank()?tr("delivery_changed"):Component.literal(error));
            return;
        }
        var result=read(page);
        if (result==null) {invalid(tr("delivery_changed"));return;}
        var previous=rows.isEmpty()?null:rows.get(index);
        waiting=null;seen=page;rows=result;index=0;count=1;
        if (previous!=null) for (int i=0;i<rows.size();i++) {
            var row=rows.get(i);
            if (row.source.equals(previous.source) && row.worker.equals(previous.worker)) {index=i;break;}
        }
        var text=page.getString("Message");
        message=text.isBlank()?null:Component.literal(text);
        buttons();
    }

    private void review(Row row) {
        if (waiting!=null || confirmation!=null || rows.isEmpty() || row!=rows.get(index)) return;
        if (seen!=getMenu().landPage()) {invalid(tr("delivery_changed"));return;}
        if (row.send() && count>=1 && count<=row.max) confirmation=request(DELIVERY_SEND,row.signature,count);
        else if (row.cancel()) confirmation=request(DELIVERY_CANCEL,row.signature,0);
        buttons();
    }
    private void submit() {
        if (waiting!=null || confirmation==null) return;
        if (seen!=getMenu().landPage() || !rows.equals(read(seen))) {invalid(tr("delivery_changed"));return;}
        send(confirmation);
    }
    private Button button(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (confirmation!=null) {
            button(12,200,140,tr("delivery_edit"),this::onClose);
            button(160,200,140,tr("confirm"),this::submit);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (rows.isEmpty()) return;
        button(12,31,76,tr("device_previous"),()->{index--;count=1;buttons();}).active=index>0;
        button(224,31,76,tr("device_next"),()->{index++;count=1;buttons();}).active=index+1<rows.size();
        var row=rows.get(index);
        if (row.send()) {
            button(174,151,28,Component.literal("−"),()->{count--;buttons();}).active=count>1;
            button(206,151,28,Component.literal("+"),()->{count++;buttons();}).active=count<row.max;
            button(238,151,62,tr("delivery_all"),()->{count=row.max;buttons();}).active=count<row.max;
        }
        if (row.send() || row.cancel())
            button(12,200,140,row.send()?tr("delivery_send"):tr("delivery_cancel"),()->review(row));
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        if (!rows.isEmpty() && waiting==null)
            g.fill(x+7,y+52,x+305,y+148,confirmation==null?0xffdac79e:0xffffe8ba);
    }
    private void wrap(GuiGraphics g,Component text,int at,int limit,int color,int mx,int my) {
        var lines=font.split(text,286);
        for (int i=0;i<Math.min(lines.size(),limit);i++)
            g.drawString(font,lines.get(i),x+13,y+at+i*10,color,false);
        if (lines.size()>limit && mx>=x+10 && mx<=x+302 && my>=y+at && my<y+at+limit*10)
            g.renderTooltip(font,font.split(text,220),mx,my);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        if (waiting!=null) {wrap(g,tr("waiting"),96,2,INK,mx,my);return;}
        if (rows.isEmpty()) {
            wrap(g,tr("delivery_target",target.toShortString()),38,2,INK,mx,my);
            if (!failed) wrap(g,tr("delivery_empty"),68,3,BROWN,mx,my);
            if (message!=null) wrap(g,message,failed?68:104,10,failed?RED:INK,mx,my);
            return;
        }
        var row=rows.get(index);
        var heading=confirmation==null?tr("device_page",index+1,rows.size())
                :row.send()?tr("delivery_check_send"):tr("delivery_check_cancel");
        g.drawString(font,heading,x+156-font.width(heading)/2,y+36,BROWN,false);
        wrap(g,tr("delivery_worker",row.worker),57,1,INK,mx,my);
        wrap(g,tr("delivery_source",row.source.toShortString()),69,1,INK,mx,my);
        wrap(g,tr("delivery_target",target.toShortString()),81,1,INK,mx,my);
        wrap(g,row.item.isBlank()?tr("delivery_no_item"):tr("delivery_item",row.item),93,2,INK,mx,my);
        wrap(g,row.state(),115,1,row.phase.equals("HELD")?RED:GREEN,mx,my);
        if (!row.reason.isBlank()) wrap(g,Component.literal(row.reason),126,2,BROWN,mx,my);
        if (row.send() || row.count>0) {
            var amount=row.send() && confirmation==null?tr("delivery_amount",count,row.max)
                    :tr("delivery_count",row.send()?count:row.count);
            g.drawString(font,amount,x+13,y+156,INK,false);
        }
        if (confirmation!=null) {
            var prompt=row.send()?tr("delivery_prompt",count,bin)
                    :row.phase.equals("CARRYING")?tr("delivery_return"):tr("delivery_release");
            wrap(g,prompt,175,2,INK,mx,my);
        } else if (message!=null) wrap(g,message,175,2,GREEN,mx,my);
    }
}
