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
import static frontier.LandBook.Action.*;

/** The only path from this screen to a debit is the second, explicit signature. */
final class AdvanceScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26;
    private final LandBookScreen parent;
    private CompoundTag seen, page=new CompoundTag();
    private int x,y,index,amount=1,ticks;
    private boolean waiting,confirm,timeout;

    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    AdvanceScreen(LandBookScreen parent) {
        super(tr("advance_title"));
        this.parent=parent;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen() {return false;}
    @Override protected void init() {
        x=(width-300)/2;y=(height-212)/2;
        confirm=false;
        if (!waiting) request(false);
        else buttons();
    }
    private void request(boolean issue) {
        if (waiting || issue && (!confirm || !page.contains("Offer"))) return;
        var menu=getMenu();
        var core=menu.corePos();
        seen=menu.landPage();
        waiting=true;confirm=false;timeout=false;ticks=0;
        PacketDistributor.sendToServer(new LandBook.Request(menu.containerId,issue?ADVANCE:ADVANCE_REVIEW,
                core,core,core,issue?page.getUUID("Employee"):LandBook.NONE,
                issue?page.getLong("Offer"):0,issue?amount:index));
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (!waiting) return;
        var reply=getMenu().landPage();
        if (reply!=seen && reply!=null && (ADVANCE_REVIEW.name().equals(reply.getString("Action"))
                || ADVANCE.name().equals(reply.getString("Action")))) {
            page=reply;
            if (page.contains("EmployeeIndex")) index=page.getInt("EmployeeIndex");
            amount=Math.max(1,Math.min(page.getInt("Wage"),page.getInt("Price")));
        } else if (++ticks>=100) timeout=true;
        else return;
        waiting=false;buttons();
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void change(int by) {
        amount=Math.clamp(amount+by,1,page.getInt("Wage"));
        confirm=false;buttons();
    }
    private boolean selectable() {
        return !timeout && page.getBoolean("Success") && page.hasUUID("Employee") && page.contains("Offer");
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting) return;
        button(234,6,59,tr("refresh"),()->request(false));
        if (page.getInt("Employees")>1) {
            button(10,36,26,Component.literal("←"),()->{index--;request(false);});
            button(264,36,26,Component.literal("→"),()->{index++;request(false);});
        }
        if (!selectable()) return;
        button(12,117,38,Component.literal("−10"),()->change(-10));
        button(52,117,30,Component.literal("−1"),()->change(-1));
        button(218,117,30,Component.literal("+1"),()->change(1));
        button(250,117,38,Component.literal("+10"),()->change(10));
        if (confirm) {
            button(12,182,93,tr("advance_edit"),()->{confirm=false;buttons();});
            button(108,182,180,tr("advance_sign",amount),()->request(true));
        } else button(12,182,276,tr("advance_check"),()->{confirm=true;buttons();});
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+302,y+214,0xff412c21);
        g.fill(x,y,x+300,y+212,0xffeadbb5);
        g.fill(x+2,y+2,x+298,y+28,0xff394638);
        g.fill(x+8,y+79,x+292,y+108,0xffdac79e);
    }
    private void line(GuiGraphics g,int top,Component content) {
        g.drawString(font,content,x+150-font.width(content)/2,y+top,INK,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+150,y+11,0xffffe8ba);
        if (waiting || timeout || !page.getBoolean("Success")) {
            g.drawWordWrap(font,waiting?tr("waiting"):timeout?tr("advance_timeout"):
                    Component.literal(page.getString("Error")),x+12,y+82,276,waiting?INK:0xff862823);
            return;
        }
        if (!page.hasUUID("Employee")) {line(g,89,tr("advance_empty"));return;}
        line(g,41,tr("advance_worker",page.getString("Role"),page.getUUID("Employee").toString().substring(0,8),
                index+1,page.getInt("Employees")));
        line(g,61,tr("advance_work",BlockPos.of(page.getLong("Work")).toShortString()));
        line(g,83,tr("advance_paid",page.getInt("Wage"),page.getInt("Advanced")));
        line(g,96,tr("advance_left",selectable()?page.getInt("Wage")-amount:page.getInt("Remaining")));
        if (!selectable()) {
            line(g,139,ADVANCE.name().equals(page.getString("Action"))?tr("advance_done",page.getInt("Advanced")):
                    tr("advance_closed"));
            return;
        }
        line(g,122,tr("advance_amount",amount));
        g.drawWordWrap(font,confirm?tr("advance_confirm",amount,page.getInt("Wage")-amount):
                tr("advance_hint",page.getInt("Price")),x+12,y+145,276,INK);
    }
}
