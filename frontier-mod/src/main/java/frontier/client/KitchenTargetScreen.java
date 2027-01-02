package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.FARM_TARGET_SET;
import static frontier.LandBook.Action.FARM_TARGET_VIEW;

/** Only the last signed stock snapshot can authorize a change. Never retry a write on timeout. */
final class KitchenTargetScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final KitchenOrderScreen parent;
    private final BlockPos store,pot;
    private CompoundTag seen,page;
    private LandBook.Request waiting,review;
    private Component problem,tooltip;
    private int x,y,ticks,batches,limit;

    KitchenTargetScreen(KitchenOrderScreen parent,BlockPos store,BlockPos pot) {
        super(tr("target_title"));
        this.parent=parent;
        this.store=store;
        this.pot=pot;
    }
    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen() {return false;}
    @Override protected void init() {
        x=(width-304)/2;y=(height-226)/2;
        if (waiting==null && page==null && problem==null) refresh();
        else buttons();
    }

    private void refresh() {
        send(new LandBook.Request(getMenu().containerId,FARM_TARGET_VIEW,store,store,pot,LandBook.NONE,0,0));
    }
    private void prepare(boolean stop) {
        int choice=stop?LandBook.targetChoice(0,0):LandBook.targetChoice(batches,limit);
        review=new LandBook.Request(getMenu().containerId,FARM_TARGET_SET,store,store,pot,LandBook.NONE,
                page.getLong("Signature"),choice);
        buttons();
    }
    private void send(LandBook.Request request) {
        if (waiting!=null || request==null) return;
        seen=getMenu().landPage();
        if (request.action()==FARM_TARGET_SET && (request!=review || page!=seen || request.revision()==0)) {
            fail(tr("target_changed"));return;
        }
        waiting=request;ticks=0;review=null;problem=null;
        PacketDistributor.sendToServer(request);
        buttons();
    }
    private void fail(Component message) {
        waiting=null;review=null;page=null;problem=message;buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (waiting==null) return;
        var reply=getMenu().landPage();
        if (reply==null || reply==seen || !waiting.action().name().equals(reply.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!reply.getBoolean("Success")) {fail(Component.literal(reply.getString("Error")));return;}
        boolean saved=waiting.action()==FARM_TARGET_SET;
        int n=reply.getInt("Batches"),money=reply.getInt("Limit");
        if (reply.getLong("Store")!=store.asLong() || reply.getLong("Pot")!=pot.asLong()
                || !(n==0 && money==0 || n>=1 && n<=16 && money>=1 && money<=999)
                || (saved ? waiting.choice()!=LandBook.targetChoice(n,money) || reply.getLong("Signature")!=0
                          : reply.getLong("Signature")==0)) {
            fail(tr("target_changed"));return;
        }
        page=reply;waiting=null;
        batches=n==0?1:n;
        limit=n==0?9:money;
        buttons();
    }

    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void adjust(int left,int top,int width,int by,boolean count) {
        int value=(count?batches:limit)+by;
        if (value<1 || value>(count?16:999)) return;
        button(left,top,width,Component.literal((by>0?"+":"−")+Math.abs(by)),()->{
            if (count) batches=value;
            else limit=value;
            buttons();
        });
    }
    private void buttons() {
        clearWidgets();
        button(7,6,48,tr("back"),this::onClose);
        if (waiting!=null) return;
        button(236,6,61,tr("refresh"),this::refresh);
        if (page==null) return;
        if (page.getLong("Signature")==0) {
            button(12,199,280,tr("advance_edit"),this::refresh);
            return;
        }
        boolean paused=page.getBoolean("Paused");
        if (review!=null) {
            button(12,199,96,tr("advance_edit"),()->{review=null;buttons();});
            button(112,199,180,review.choice()==0?tr("target_stop"):paused?tr("target_resume"):tr("confirm"),()->send(review));
            return;
        }
        adjust(12,105,34,-1,true);
        adjust(258,105,34,1,true);
        int[] steps={1,10,100};
        for (int i=0;i<steps.length;i++) {
            adjust(76-i*32,126,30,-steps[i],false);
            adjust(198+i*32,126,30,steps[i],false);
        }
        boolean enabled=page.getInt("Batches")!=0;
        if (enabled) button(12,199,96,tr("target_stop"),()->prepare(true));
        if (paused || page.getInt("Batches")!=batches || page.getInt("Limit")!=limit)
            button(enabled?112:12,199,enabled?180:280,paused?tr("target_resume"):tr("target_review"),()->prepare(false));
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+306,y+228,0xff412c21);
        g.fill(x,y,x+304,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+302,y+27,0xff394638);
        g.fill(x+6,y+31,x+298,y+101,0xffdac79e);
    }
    private void wrap(GuiGraphics g,Component text,int top,int rows,int color,int mx,int my) {
        var lines=font.split(text,280);
        for (int i=0;i<Math.min(lines.size(),rows);i++) g.drawString(font,lines.get(i),x+12,y+top+i*10,color,false);
        if (lines.size()>rows && mx>=x+10 && mx<x+294 && my>=y+top && my<y+top+10*rows) tooltip=text;
    }
    private void center(GuiGraphics g,Component text,int top) {
        g.drawString(font,text,x+152-font.width(text)/2,y+top,GREEN,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+152,y+11,0xffffe8ba);
        tooltip=null;
        if (waiting!=null || problem!=null) {
            wrap(g,problem==null?tr("waiting"):problem,43,12,problem==null?INK:RED,mx,my);
        } else {
            renderStock(g,mx,my);
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
    private void renderStock(GuiGraphics g,int mx,int my) {
        long period=page.getLong("Period")+1;
        int n=page.getInt("Batches");
        wrap(g,tr("target_fresh",page.getInt("Carrots"),page.getInt("Cabbages")),35,1,INK,mx,my);
        wrap(g,tr("target_recipe"),46,1,INK,mx,my);
        wrap(g,n==0?tr("target_off",period):tr("target_current",period,n,page.getInt("Limit")),58,1,GREEN,mx,my);
        wrap(g,tr("target_money",page.getLong("Spent"),page.getLong("Reserved")),69,1,INK,mx,my);
        wrap(g,Component.literal(page.getString("Status")),80,2,page.getBoolean("Paused")?RED:GREEN,mx,my);
        if (page.getLong("Signature")==0) {
            wrap(g,n==0?tr("target_stopped"):tr("target_saved"),117,6,GREEN,mx,my);
        } else if (review!=null) {
            wrap(g,tr("target_address",store.toShortString()),109,2,INK,mx,my);
            if (review.choice()==0) wrap(g,tr("target_disable"),136,5,RED,mx,my);
            else {
                center(g,tr("target_batches",batches,2*batches,batches),133);
                wrap(g,tr("target_apply",limit),149,5,INK,mx,my);
            }
        } else {
            center(g,tr("target_batches",batches,2*batches,batches),110);
            center(g,tr("target_limit",limit),131);
            wrap(g,tr("target_rules"),150,5,INK,mx,my);
        }
    }
}
