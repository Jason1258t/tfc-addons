package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import static frontier.LandBook.Action.*;

final class FarmTaxScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final FactoriaCoreScreen parent;
    private CompoundTag seen,page;
    private int x,y,percent,ticks;
    private boolean confirm;
    private LandBook.Action waiting;
    private Component problem;

    FarmTaxScreen(FactoriaCoreScreen parent) {
        super(tr("tax_title"));
        this.parent=parent;
    }
    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override protected void init() {
        x=(width-300)/2;y=(height-210)/2;
        if (waiting==null) request(false);
        else buttons();
    }
    private void request(boolean save) {
        if (waiting!=null || save && (!confirm || page==null || page.getLong("Signature")==0)) return;
        var m=getMenu();
        var core=m.corePos();
        seen=m.landPage();
        problem=null;confirm=false;ticks=0;
        waiting=save?FARM_TAX_SET:FARM_TAX_VIEW;
        PacketDistributor.sendToServer(new LandBook.Request(m.containerId,waiting,core,core,core,
                LandBook.NONE,save?page.getLong("Signature"):0,save?percent:0));
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (waiting==null) return;
        var reply=getMenu().landPage();
        if (reply!=null && reply!=seen && waiting.name().equals(reply.getString("Action"))) {
            if (!reply.getBoolean("Success")) problem=Component.literal(reply.getString("Error"));
            else {
                page=reply;
                percent=effective(page)/100;
            }
        } else if (++ticks>=100) problem=tr("timeout");
        else return;
        waiting=null;buttons();
    }
    private static int effective(CompoundTag page) {
        return page.getInt("NextRate")<0?page.getInt("Rate"):page.getInt("NextRate");
    }
    static Component nextPeriod(CompoundTag page) {
        return tr(page.getInt("NextRate")<0?"tax_unchanged":"tax_next",
                page.getLong("Period")+2,rate(effective(page)));
    }
    private static String rate(int bps) {return java.math.BigDecimal.valueOf(bps,2).stripTrailingZeros().toPlainString()+" %";}
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,48,tr("back"),this::onClose);
        if (waiting!=null) return;
        button(232,6,61,tr("refresh"),()->request(false));
        if (problem!=null || page==null || page.getLong("Signature")==0) return;
        if (confirm) {
            button(10,181,98,tr("advance_edit"),()->{confirm=false;buttons();});
            button(113,181,177,tr("confirm"),()->request(true));
        } else {
            for (int by:new int[]{-10,-1,1,10}) {
                int left=switch (by) {case -10->10;case -1->53;case 1->207;default->250;};
                if (percent+by>=0 && percent+by<=100)
                    button(left,90,40,Component.literal((by>0?"+":"")+by),()->{percent+=by;buttons();});
            }
            if (percent*100!=effective(page)) button(10,181,280,tr("tax_review"),()->{confirm=true;buttons();});
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+302,y+212,0xff412c21);
        g.fill(x,y,x+300,y+210,0xffeadbb5);
        g.fill(x+2,y+2,x+298,y+27,0xff394638);
        g.fill(x+7,y+32,x+293,y+83,0xffdac79e);
    }
    private void wrap(GuiGraphics g,Component text,int start,int max,int color) {
        var lines=font.split(text,276);
        for (int i=0;i<Math.min(lines.size(),max);i++) g.drawString(font,lines.get(i),x+12,y+start+10*i,color,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+150,y+11,0xffffe8ba);
        if (waiting!=null || problem!=null) {
            wrap(g,problem==null?tr("waiting"):problem,39,12,problem==null?INK:RED);return;
        }
        long next=page.getLong("Period")+2;
        wrap(g,tr("tax_current",next-1,rate(page.getInt("Rate"))),39,2,INK);
        wrap(g,nextPeriod(page),61,2,GREEN);
        if (page.getLong("Signature")==0) {wrap(g,tr("tax_saved"),99,6,GREEN);return;}
        String value=rate(percent*100);
        g.drawString(font,value,x+150-font.width(value)/2,y+95,INK,false);
        wrap(g,confirm?tr("tax_confirm",value,next):tr("tax_hint"),118,6,INK);
    }
}
