package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandBook.Action;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** Owner's list. A resident's row only reports a need, it never triggers a purchase. */
final class KitchenScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int PAPER=0xffeadbb5, INK=0xff312e26, GREEN=0xff264b36, RED=0xff842922;
    private static final int PER_PAGE=3;
    private final FactoriaCoreScreen parent;
    private CompoundTag seen,page=new CompoundTag();
    private int x,y,index,first,ticks;
    private boolean waiting,confirm,timeout;

    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    KitchenScreen(FactoriaCoreScreen parent) {
        super(tr("kitchen_title"));
        this.parent=parent;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen() {return false;}
    @Override protected void init() {
        x=(width-304)/2;y=(height-220)/2;
        confirm=false;
        if (!waiting) request(Action.KITCHENS);
        else buttons();
    }
    private void request(Action action) {
        boolean retire=action==Action.REMOVE_COUNTER, visit=action==Action.PANTRY_VISIT;
        if (waiting || retire && (!confirm || !page.hasUUID("Seal")) || visit && !page.hasUUID("Visit")) return;
        var m=getMenu();
        var core=m.corePos();
        seen=m.landPage();
        waiting=true;confirm=false;timeout=false;ticks=0;
        PacketDistributor.sendToServer(new LandBook.Request(m.containerId,action,core,
                retire || visit?BlockPos.of(page.getLong("Store")):core,core,
                retire || visit?page.getUUID(visit?"Visit":"Seal"):LandBook.NONE,
                retire || visit?page.getLong("Version"):0,index));
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (!waiting) return;
        var reply=getMenu().landPage();
        if (reply!=seen && reply!=null && ("KITCHENS".equals(reply.getString("Action"))
                || "PANTRY_VISIT".equals(reply.getString("Action"))
                || "REMOVE_COUNTER".equals(reply.getString("Action")) || "MARK_COUNTER".equals(reply.getString("Action")))) {
            page=reply;
            if (page.getBoolean("Success") && page.getBoolean("Armed")) {
                minecraft.player.closeContainer();
                minecraft.player.displayClientMessage(page.contains("Store") && "PANTRY_VISIT".equals(page.getString("Action"))
                        ?Component.literal(BlockPos.of(page.getLong("Store")).toShortString()+" · ").append(tr("kitchen_visit_hint"))
                        :tr("kitchen_armed"),false);
                return;
            }
            index=page.getInt("Index");
            if (first>=size()) first=0;
        } else if (++ticks>=100) timeout=true;
        else return;
        waiting=false;buttons();
    }
    private int size() {return page.getList("People",Tag.TAG_COMPOUND).size();}
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,17).build());
    }
    private void orders() {
        minecraft.setScreen(new KitchenOrderScreen(this,BlockPos.of(page.getLong("Store")),BlockPos.of(page.getLong("Pot"))));
    }
    private void buttons() {
        clearWidgets();
        button(7,6,48,tr("back"),this::onClose);
        if (waiting) return;
        button(236,6,61,tr("refresh"),()->request(Action.KITCHENS));
        if (timeout || !page.getBoolean("Success")) return;
        if (page.getInt("Count")>1) {
            button(8,32,24,Component.literal("←"),()->{index--;request(Action.KITCHENS);});
            button(272,32,24,Component.literal("→"),()->{index++;request(Action.KITCHENS);});
        }
        if (page.getBoolean("Purchasing") && !page.hasUUID("Visit")) {
            button(12,97,280,tr("farm_orders"),this::orders);
        } else if (page.hasUUID("Seal")) {
            if (confirm) {
                button(12,97,96,tr("kitchen_keep"),()->{confirm=false;buttons();});
                button(114,97,178,tr("kitchen_confirm"),()->request(Action.REMOVE_COUNTER));
            } else button(12,97,280,tr("kitchen_retire"),()->{confirm=true;buttons();});
        } else if (page.hasUUID("Visit")) {
            button(12,97,100,tr("farm_visit"),()->request(Action.PANTRY_VISIT));
            button(115,97,79,tr("farm_orders"),this::orders);
            button(197,97,95,tr("kitchen_mark_short"),()->request(Action.MARK_COUNTER));
        } else if (page.getInt("Cooks")>0)
            button(12,97,280,tr("kitchen_mark"),()->request(Action.MARK_COUNTER));
        if (first>0) button(242,119,24,Component.literal("←"),()->{first-=PER_PAGE;buttons();});
        if (first+PER_PAGE<size()) button(270,119,24,Component.literal("→"),()->{first+=PER_PAGE;buttons();});
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+306,y+222,0xff412c21);
        g.fill(x,y,x+304,y+220,PAPER);
        g.fill(x+2,y+2,x+302,y+27,0xff394638);
        g.fill(x+6,y+117,x+298,y+138,0xffdac79e);
    }
    private void wrap(GuiGraphics g,Component text,int at,int limit,int color) {
        var lines=font.split(text,280);
        for (int i=0;i<Math.min(lines.size(),limit);i++)
            g.drawString(font,lines.get(i),x+12,y+at+i*10,color,false);
    }
    private Component stage() {
        int amount=page.getInt("OrderCount");
        return switch(page.getString("OrderStage")) {
            case "PICKUP" -> tr("kitchen_pickup",amount);
            case "BOWL" -> tr("kitchen_bowl");
            case "LOAD" -> tr("kitchen_load",amount);
            case "REFILL" -> tr("kitchen_refill");
            case "IGNITE" -> tr("kitchen_ignite",amount);
            case "COOK" -> tr("kitchen_boil",amount);
            case "POUR" -> tr("kitchen_pour");
            case "RETURN" -> tr("kitchen_return",amount);
            case "READY" -> tr("kitchen_serve",amount);
            case "SERVED" -> tr("kitchen_served");
            case "HELD" -> tr("kitchen_held");
            default -> Component.empty();
        };
    }

    private Component counter(GuiGraphics g,int mx,int my) {
        var addresses=tr("kitchen_store",BlockPos.of(page.getLong("Store")).toShortString(),
                BlockPos.of(page.getLong("Pot")).toShortString());
        var step=stage();
        boolean current=!step.getString().isBlank();
        var note=Component.literal(page.getString(page.contains("OrderNote")?"OrderNote":"Reason"));
        String compact=addresses.getString().replace(", ",",").replace("  ·  "," · ");
        var shortAddress=font.width(addresses)<=280?addresses.getString()
                :font.width(compact)<=280?compact:font.plainSubstrByWidth(compact,268)+"…";
        g.drawString(font,shortAddress,x+12,y+52,INK,false);
        boolean held=page.getString("OrderStage").equals("HELD");
        if (current) wrap(g,step,63,1,held?RED:GREEN);
        int start=current?75:64,lines=current?2:3;
        wrap(g,note,start,lines,page.getBoolean("Ready")?GREEN:RED);
        if (mx>=x+10 && mx<=x+294) {
            if (my>=y+52 && my<y+62 && font.width(addresses)>280) return addresses;
            if (my>=y+start && my<y+start+lines*10 && font.split(note,280).size()>lines) return note;
        }
        return null;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,page.getBoolean("Retired")?tr("kitchen_retired"):title,x+152,y+10,0xffffe8ba);
        if (waiting || timeout || !page.getBoolean("Success")) {
            wrap(g,waiting?tr("waiting"):timeout?tr("advance_timeout"):
                    Component.literal(page.getString("Error")),54,6,waiting?INK:RED);
            return;
        }
        int count=page.getInt("Count");
        var heading=count==0?tr("kitchen_empty"):tr("kitchen_counter",index+1,count,page.getInt("Price"));
        g.drawString(font,heading,x+152-font.width(heading)/2,y+36,GREEN,false);
        Component tooltip=null;
        if (count==0) {
            wrap(g,page.getInt("Cooks")==0?tr("kitchen_hire"):tr("kitchen_start"),55,4,INK);
        } else tooltip=counter(g,mx,my);
        int returns=page.getInt("Returns");
        g.drawString(font,returns==0?tr("kitchen_people",size()):tr("kitchen_claims",returns,size()-returns),
                x+12,y+123,INK,false);
        var people=page.getList("People",Tag.TAG_COMPOUND);
        if (people.isEmpty()) wrap(g,tr("kitchen_no_people"),148,5,INK);
        for (int i=first;i<Math.min(first+PER_PAGE,people.size());i++) {
            var row=people.getCompound(i);
            int top=143+(i-first)*25;
            wrap(g,Component.literal(row.getString("Role")+" · "+BlockPos.of(row.getLong("Work")).toShortString()),top,1,GREEN);
            var reason=row.getString("State");
            String shortText=font.width(reason)<=280?reason:font.plainSubstrByWidth(reason,268)+"…";
            g.drawString(font,shortText,x+12,y+top+10,INK,false);
            if (!reason.equals(shortText) && mx>=x+10 && mx<=x+294 && my>=y+top && my<y+top+23)
                tooltip=Component.literal(reason);
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,210),mx,my);
    }
}
