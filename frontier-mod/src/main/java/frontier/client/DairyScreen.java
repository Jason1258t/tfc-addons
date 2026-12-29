package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.*;

/** The only request repeated by this screen is a read of an active job. */
final class DairyScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final FactoriaCoreScreen parent;
    private final int[] index=new int[3];
    private int x,y,ticks,species;
    private CompoundTag seen,page;
    private Request waiting,quote,approval;
    private UUID worker;
    private ListTag animals=new ListTag(),barrels=new ListTag();
    private Component problem,tooltip;
    private boolean started;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    DairyScreen(FactoriaCoreScreen parent) {
        super(tr("dairy_title"));
        this.parent=parent;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (approval!=null) refresh();
        else minecraft.setScreen(parent);
    }
    @Override protected void init() {
        x=(width-312)/2;
        y=(height-230)/2;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    void manageMap() {minecraft.setScreen(new LandBookScreen(parent).penMap());}
    void resumePens() {
        page=null;started=false;
        minecraft.setScreen(this);
    }
    private void selectHerd() {
        index[1]=0;
        if (rows(0).isEmpty()) {animals=new ListTag();barrels=new ListTag();return;}
        var person=row(0);
        animals=LandBook.dairyAnimals(page,person.hasUUID("Id")?person.getUUID("Id"):LandBook.NONE);
        selectReceiver();
    }
    private void selectReceiver() {
        index[2]=0;
        barrels=animals.isEmpty()?new ListTag():LandBook.dairyBarrels(page,row(0).getUUID("Id"),LandBook.milkSpecies(row(1)));
    }
    private void refresh() {send(LandBook.dairyList(getMenu().containerId,getMenu().corePos()));}
    private void send(Request q) {
        if (waiting!=null) return;
        if (q.action()!=DAIRY_LIST && (page==null || page!=getMenu().landPage())) {fail(tr("dairy_changed"));return;}
        seen=getMenu().landPage();
        waiting=q;approval=null;ticks=0;problem=null;
        PacketDistributor.sendToServer(q);
        buttons();
    }
    private void fail(Component message) {
        waiting=approval=null;page=null;problem=message;
        buttons();
    }
    private boolean picking() {return page!=null && page.contains("Workers",Tag.TAG_LIST);}
    private ListTag rows(int n) {return n==1?animals:n==2?barrels:page.getList("Workers",Tag.TAG_COMPOUND);}
    private CompoundTag row(int n) {return rows(n).getCompound(index[n]);}
    private boolean ready() {
        for (int n=0;n<3;n++) {
            if (rows(n).isEmpty()) return false;
            var r=row(n);
            if (!r.contains("Reason",Tag.TAG_STRING) || !r.getString("Reason").isBlank()
                    || !r.contains(n==0?"Work":"Pos",Tag.TAG_LONG) || n<2 && !r.hasUUID("Id")
                    || n==2 && !LandBook.milkRoom(r)) return false;
        }
        return true;
    }
    private void review() {
        if (!ready()) return;
        worker=row(0).getUUID("Id");
        species=LandBook.milkSpecies(row(1));
        quote=LandBook.dairyQuote(getMenu().containerId,getMenu().corePos(),BlockPos.of(row(0).getLong("Work")),
                row(1).getUUID("Id"),BlockPos.of(row(2).getLong("Pos")));
        send(quote);
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var result=getMenu().landPage();
        if (waiting==null) {
            if (page!=null && result!=page) {fail(tr("dairy_changed"));return;}
            if (page!=null && !picking() && approval==null && ++ticks>=60) refresh();
            return;
        }
        var action=waiting.action();
        if (result==null || result==seen || !action.name().equals(result.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!result.getBoolean("Success") || result.contains("Error")) {
            var reason=result.getString("Error");
            fail(reason.isBlank()?tr("dairy_changed"):Component.literal(reason));
            return;
        }
        if (action==DAIRY_LIST) {
            String phase=result.getString("Phase");
            if (phase.isBlank() || (phase.equals("FREE") || phase.equals("DONE"))
                    && (!result.contains("Workers",Tag.TAG_LIST) || !result.contains("Animals",Tag.TAG_LIST)
                    || !result.contains("Barrels",Tag.TAG_LIST))) {fail(tr("dairy_changed"));return;}
            java.util.Arrays.fill(index,0);
        } else {
            if (!LandBook.dairyResult(quote,result,action==DAIRY_ASSIGN) || !worker.equals(result.getUUID("Worker"))
                    || LandBook.milkSpecies(result)!=species
                    || action==DAIRY_ASSIGN && result.getInt("Milk")!=page.getInt("Milk")) {
                fail(tr("dairy_changed"));return;
            }
            if (action==DAIRY_QUOTE) approval=LandBook.dairyApproval(quote,result);
        }
        page=seen=result;waiting=null;ticks=0;
        if (picking()) selectHerd();
        buttons();
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void move(int n,int by) {
        index[n]=Math.floorMod(index[n]+by,rows(n).size());
        if (n==0) selectHerd();
        if (n==1) selectReceiver();
        buttons();
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (approval!=null) {
            button(10,202,112,tr("keeper_edit"),this::refresh);
            button(128,202,174,tr("confirm"),()->send(approval));
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        button(10,202,87,tr("staff_map"),()->minecraft.setScreen(new LandBookScreen(parent).staffMap()));
        button(100,202,60,tr("pen_manage"),()->minecraft.setScreen(new PenScreen(this)));
        if (!picking()) return;
        for (int i=0;i<3;i++) if (rows(i).size()>1) {
            int n=i;
            button(10,36+40*n,21,Component.literal("←"),()->move(n,-1));
            button(281,36+40*n,21,Component.literal("→"),()->move(n,1));
        }
        if (ready()) button(163,202,139,tr("dairy_quote"),this::review);
    }

    private void wrap(GuiGraphics g,Component text,int left,int top,int width,int lines,int color,int mx,int my) {
        var parts=font.split(text,width);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+left,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+left && mx<=x+left+width && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    private void drawRow(GuiGraphics g,int n,int mx,int my) {
        int top=35+40*n;
        if (rows(n).isEmpty()) {
            var help=switch (n) {
                case 0 -> tr("dairy_no_worker");
                case 1 -> tr("dairy_no_cow");
                default -> animals.isEmpty()?tr("dairy_auto_barrel"):tr("dairy_bound_barrel");
            };
            wrap(g,help,13,top+3,286,3,RED,mx,my);
            return;
        }
        var r=row(n);
        String number=(index[n]+1)+"/"+rows(n).size();
        String point=BlockPos.of(r.getLong(n==0?"Work":"Pos")).toShortString();
        String problem=r.getString("Reason");
        if (n==2 && problem.isBlank() && !LandBook.milkRoom(r))
            problem=tr("pen_batch",r.getInt("Milk"),LandBook.milkCapacity(r)).getString();
        var label=switch(n) {
            case 0 -> tr("dairy_worker",number,point);
            case 1 -> tr("dairy_cow",PenScreen.milk(LandBook.milkSpecies(r)),number,point);
            default -> tr("dairy_barrel",number,point);
        };
        var detail=switch(n) {
            case 0 -> Component.literal(r.getString("Name"));
            case 1 -> Component.literal(r.getString("Name")+" · "+r.getString("Care"));
            default -> tr("dairy_milk",r.getInt("Milk"),LandBook.milkCapacity(r));
        };
        wrap(g,label,36,top+3,240,1,INK,mx,my);
        wrap(g,problem.isBlank()?detail:Component.literal(problem),36,top+15,240,2,problem.isBlank()?GREEN:RED,mx,my);
    }
    private int currentSpecies() {
        if (page.contains("Species")) return LandBook.milkSpecies(page);
        if (page.hasUUID("Worker") && page.contains("Receiver",Tag.TAG_LONG))
            for (var entry:page.getList("Pens",Tag.TAG_COMPOUND)) {
                var assigned=(CompoundTag)entry;
                if (assigned.hasUUID("Worker") && assigned.getUUID("Worker").equals(page.getUUID("Worker"))
                        && assigned.getLong("Receiver")==page.getLong("Receiver")) return LandBook.milkSpecies(assigned);
            }
        return -1;
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        for (int i=0;i<(picking()?3:1);i++)
            g.fill(x+7,y+33+40*i,x+305,y+(picking()?71+40*i:194),approval==null?0xffdac79e:0xffffe8ba);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        if (waiting!=null && (page==null || waiting.action()!=DAIRY_LIST || !page.contains("Status")))
            wrap(g,tr("waiting"),13,45,286,2,INK,mx,my);
        else if (problem!=null) wrap(g,problem,13,45,286,13,RED,mx,my);
        else if (approval!=null) wrap(g,PenScreen.milk(species).copy().append("\n").append(page.getString("Estimate")),
                13,43,286,14,INK,mx,my);
        else if (picking()) {
            for (int n=0;n<3;n++) drawRow(g,n,mx,my);
            var text=Component.literal(page.getString("Status"));
            if (page.getBoolean("Partial")) text.append("\n").append(tr("dairy_partial"));
            else if (rows(0).isEmpty()) text.append("\n").append(tr("dairy_map_hint"));
            wrap(g,text,13,156,286,4,INK,mx,my);
        } else if (page!=null) {
            var state=Component.literal(page.getString("Status"));
            int current=currentSpecies();
            if (current>=0) state.append("\n").append(PenScreen.milk(current));
            if (page.contains("WorkerName")) state.append("\n").append(page.getString("WorkerName"));
            if (page.contains("CowName")) state.append("\n").append(page.getString("CowName")+" · "
                    +BlockPos.of(page.getLong("CowPos")).toShortString());
            wrap(g,state,13,45,286,6,INK,mx,my);
            if (page.contains("Work",Tag.TAG_LONG) && page.contains("Receiver",Tag.TAG_LONG)) {
                wrap(g,tr("dairy_route",BlockPos.of(page.getLong("Work")).toShortString(),
                        BlockPos.of(page.getLong("Receiver")).toShortString()),13,113,286,6,GREEN,mx,my);
            }
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
