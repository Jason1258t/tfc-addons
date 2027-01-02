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

/** The map supplies the two corners. The settlement book supplies the worker and receiver, never an animal ID. */
final class PenScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private static final String WORKERS="Workers",BARRELS="Barrels",PENS="Pens";
    private final FactoriaCoreMenu menu;
    private final Runnable back,openMap;
    private final BlockPos first,last;
    private UUID origin;
    private CompoundTag seen,roster;
    private ListTag barrels=new ListTag();
    private int species;
    private int x,y,worker,receiver,pen,ticks;
    private boolean started;
    private Request waiting,quote,approval;
    private Component problem,receipt;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    PenScreen(LandBookScreen parent,BlockPos a,BlockPos b) {
        super(tr("pen_title"));
        menu=parent.getMenu();
        back=parent::resumePen;
        openMap=null;
        first=a;last=b;
    }
    PenScreen(DairyScreen parent) {
        super(tr("pen_manage"));
        menu=parent.getMenu();
        back=parent::resumePens;
        openMap=parent::manageMap;
        first=last=null;
    }
    private PenScreen(PenScreen parent,int next) {
        super(tr("pen_add"));
        menu=parent.getMenu();
        back=parent::resume;
        openMap=null;
        var row=parent.selected(PENS);
        origin=row.getUUID("Pen");
        first=BlockPos.of(row.getLong("First"));
        last=BlockPos.of(row.getLong("Last"));
        species=next;
    }
    private void resume() {started=false;minecraft.setScreen(this);}
    private Component returnLabel() {return origin==null?tr("pen_return"):tr("pen_manage");}
    private boolean manager() {return openMap!=null;}
    @Override public FactoriaCoreMenu getMenu() {return menu;}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {back.run();}
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        if (started) {buttons();return;}
        started=true;
        if (!manager() && !LandBook.penBounds(first,last)) fail(tr("pen_bounds"));
        else refresh();
    }
    private void refresh() {send(LandBook.dairyList(menu.containerId,menu.corePos()));}
    private void send(Request request) {
        if (waiting!=null) return;
        if (request==null || request.action()!=DAIRY_LIST && seen!=menu.landPage()) {fail(tr("pen_changed"));return;}
        seen=menu.landPage();waiting=request;approval=null;ticks=0;
        problem=receipt=null;
        PacketDistributor.sendToServer(request);
        buttons();
    }
    private void fail(Component message) {
        problem=message;
        approval=waiting=null;
        buttons();
    }
    private ListTag rows(String key) {return key.equals(BARRELS)?barrels:roster.getList(key,Tag.TAG_COMPOUND);}
    private CompoundTag selected(String key) {
        return rows(key).getCompound(key.equals(WORKERS)?worker:key.equals(BARRELS)?receiver:pen);
    }
    private Component issue(String key,CompoundTag row) {
        String reason=row.getString("Reason");
        if (!reason.isBlank()) return Component.literal(reason);
        if (key.equals(WORKERS) && row.hasUUID("Id")) for (var entry:rows(PENS)) {
            var assigned=(CompoundTag)entry;
            if (!assigned.hasUUID("Worker") || !row.getUUID("Id").equals(assigned.getUUID("Worker"))) continue;
            var a=BlockPos.of(assigned.getLong("First"));
            var b=BlockPos.of(assigned.getLong("Last"));
            if (!BlockPos.min(a,b).equals(BlockPos.min(first,last)) || !BlockPos.max(a,b).equals(BlockPos.max(first,last)))
                return tr("pen_taken");
            if (LandBook.milkSpecies(assigned)==species) return tr("pen_duplicate");
        }
        if (key.equals(BARRELS) && !LandBook.milkRoom(row)) return tr("pen_batch",row.getInt("Milk"),LandBook.milkCapacity(row));
        return null;
    }
    private int available(String key) {
        var list=rows(key);
        for (int i=0;i<list.size();i++) if (issue(key,list.getCompound(i))==null) return i;
        return 0;
    }
    private int nextSpecies(CompoundTag row) {
        if (!row.hasUUID("Worker") || !row.hasUUID("Pen")) return -1;
        boolean[] used=new boolean[3];
        for (var entry:rows(PENS)) {
            var assigned=(CompoundTag)entry;
            int kind=LandBook.milkSpecies(assigned);
            if (kind>=0 && assigned.hasUUID("Worker") && row.getUUID("Worker").equals(assigned.getUUID("Worker")))
                used[kind]=true;
        }
        for (int kind=0;kind<used.length;kind++) if (!used[kind]) return kind;
        return -1;
    }
    private int attachedWorker() {
        for (var entry:rows(PENS)) {
            var assigned=(CompoundTag)entry;
            if (!assigned.hasUUID("Pen") || !origin.equals(assigned.getUUID("Pen"))
                    || assigned.getLong("First")!=first.asLong() || assigned.getLong("Last")!=last.asLong()
                    || !assigned.hasUUID("Worker")) continue;
            var workers=rows(WORKERS);
            for (int i=0;i<workers.size();i++) {
                var person=workers.getCompound(i);
                if (person.hasUUID("Id") && assigned.getUUID("Worker").equals(person.getUUID("Id"))) return i;
            }
        }
        return -1;
    }
    private void chooseSpecies(int kind) {
        species=kind;
        barrels=LandBook.dairyBarrels(roster,LandBook.NONE,species);
        receiver=available(BARRELS);
    }
    private boolean canQuote() {
        return !rows(WORKERS).isEmpty() && !rows(BARRELS).isEmpty()
                && selected(WORKERS).hasUUID("Id") && selected(WORKERS).contains("Work",Tag.TAG_LONG)
                && selected(BARRELS).contains("Pos",Tag.TAG_LONG)
                && issue(WORKERS,selected(WORKERS))==null && issue(BARRELS,selected(BARRELS))==null;
    }
    private void review() {
        if (!canQuote()) return;
        quote=LandBook.penQuote(menu.containerId,first,last,selected(WORKERS).getUUID("Id"),
                BlockPos.of(selected(BARRELS).getLong("Pos")),species);
        send(quote);
    }
    private void stop() {
        if (seen!=menu.landPage()) {fail(tr("pen_changed"));return;}
        approval=LandBook.penStop(menu.containerId,selected(PENS));
        if (approval==null) fail(tr("pen_changed"));
        else buttons();
    }
    private void sign() {
        if (approval==null) return;
        var current=manager()?LandBook.penStop(menu.containerId,selected(PENS)):LandBook.penApproval(quote,seen);
        if (!approval.equals(current)) {fail(tr("pen_changed"));return;}
        send(approval);
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=menu) {minecraft.setScreen(null);return;}
        var response=menu.landPage();
        if (waiting==null) {
            if (problem==null && receipt==null && seen!=response) fail(tr("pen_changed"));
            return;
        }
        var action=waiting.action();
        if (response==null || response==seen || !action.name().equals(response.getString("Action"))) {
            if (++ticks>=100) fail(tr("timeout"));
            return;
        }
        if (!response.getBoolean("Success") || response.contains("Error")) {
            var reason=response.getString("Error");
            fail(reason.isBlank()?tr("pen_changed"):Component.literal(reason));
            return;
        }
        if (action==DAIRY_LIST) {
            if (!response.contains(PENS,Tag.TAG_LIST)) {fail(tr("pen_changed"));return;}
            var prior=manager() && roster!=null && !rows(PENS).isEmpty()?selected(PENS):null;
            roster=response;
            pen=0;
            if (prior!=null && prior.hasUUID("Pen")) {
                var list=rows(PENS);
                for (int i=0;i<list.size();i++) if (list.getCompound(i).hasUUID("Pen")
                        && prior.getUUID("Pen").equals(list.getCompound(i).getUUID("Pen"))) {pen=i;break;}
            }
            if (!manager() && roster.contains(WORKERS,Tag.TAG_LIST)) {
                worker=origin==null?available(WORKERS):attachedWorker();
                if (worker<0) {fail(tr("pen_changed"));return;}
                chooseSpecies(species);
            }
        } else if (action==PEN_STOP) {
            if (!LandBook.penStopped(waiting,selected(PENS),response)) {fail(tr("pen_changed"));return;}
            receipt=tr("pen_stopped");
        } else {
            if (!LandBook.penResult(quote,response,action==PEN_ASSIGN)
                    || response.getLong("Work")!=selected(WORKERS).getLong("Work")) {fail(tr("pen_changed"));return;}
            if (action==PEN_QUOTE) approval=LandBook.penApproval(quote,response);
            else receipt=tr("pen_assigned");
        }
        waiting=null;seen=response;
        buttons();
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void move(String key,int by) {
        int n=rows(key).size();
        if (key.equals(WORKERS)) worker=Math.floorMod(worker+by,n);
        else if (key.equals(BARRELS)) receiver=Math.floorMod(receiver+by,n);
        else pen=Math.floorMod(pen+by,n);
        buttons();
    }
    private void arrows(String key,int top) {
        if (rows(key).size()<2) return;
        button(10,top,21,Component.literal("←"),()->move(key,-1));
        button(281,top,21,Component.literal("→"),()->move(key,1));
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (approval!=null) {
            button(10,202,131,tr("keeper_edit"),this::refresh);
            button(146,202,156,tr("confirm"),this::sign);
            return;
        }
        if (manager() || LandBook.penBounds(first,last)) button(245,6,60,tr("refresh"),this::refresh);
        if (manager()) button(10,202,122,tr("pen_map"),openMap);
        if (problem!=null || receipt!=null) {
            button(manager()?136:10,202,manager()?166:292,manager()?tr("pen_manage"):returnLabel(),
                    manager()?this::refresh:this::onClose);
            return;
        }
        if (manager()) {
            arrows(PENS,36);
            if (!rows(PENS).isEmpty() && LandBook.penStop(menu.containerId,selected(PENS))!=null) {
                button(136,202,166,tr("pen_stop"),this::stop);
                int next=nextSpecies(selected(PENS));
                if (next>=0 && roster.contains(WORKERS,Tag.TAG_LIST))
                    button(10,175,292,tr("pen_add"),()->minecraft.setScreen(new PenScreen(this,next)));
            }
        } else {
            if (roster.contains(WORKERS,Tag.TAG_LIST)) {
                for (int i=0;i<3;i++) {
                    int kind=i;
                    var select=Button.builder(milk(kind),b->{chooseSpecies(kind);buttons();})
                            .bounds(x+10+98*i,y+60,96,18).build();
                    select.active=kind!=species;
                    addRenderableWidget(select);
                }
                if (origin==null) arrows(WORKERS,83);
                arrows(BARRELS,120);
            }
            if (canQuote()) button(10,202,292,tr("pen_quote"),this::review);
            else button(10,202,292,returnLabel(),this::onClose);
        }
    }

    private Component tooltip;
    private void wrap(GuiGraphics g,Component text,int left,int top,int width,int lines,int color,int mx,int my) {
        var parts=font.split(text,width);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+left,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+left && mx<=x+left+width && my>=y+top && my<y+top+10*lines) tooltip=text;
    }
    private static String point(CompoundTag row,String key) {return BlockPos.of(row.getLong(key)).toShortString();}
    private static Component area(BlockPos a,BlockPos b) {
        return tr("pen_area",a.toShortString(),b.toShortString(),1+Math.abs(a.getX()-b.getX()),1+Math.abs(a.getZ()-b.getZ()));
    }
    static Component milk(int species) {
        return switch (species) {
            case 0 -> tr("milk_cow");
            case 1 -> tr("milk_goat");
            case 2 -> tr("milk_yak");
            default -> tr("pen_changed");
        };
    }
    private static Component summary(CompoundTag row) {
        return tr("pen_summary",milk(LandBook.milkSpecies(row)),point(row,"Work"),point(row,"Receiver"),row.getInt("Cows"),row.getInt("Ready"));
    }
    private void choice(GuiGraphics g,String key,int top,int mx,int my) {
        boolean workerRow=key.equals(WORKERS);
        if (rows(key).isEmpty()) {
            wrap(g,workerRow?tr("dairy_no_worker"):tr("dairy_no_barrel"),13,top,286,3,RED,mx,my);
            return;
        }
        var row=selected(key);
        String number=((workerRow?worker:receiver)+1)+"/"+rows(key).size();
        var label=workerRow?tr("dairy_worker",number,point(row,"Work")):tr("dairy_barrel",number,point(row,"Pos"));
        var reason=issue(key,row);
        var detail=workerRow?Component.literal(row.getString("Name")):tr("dairy_milk",row.getInt("Milk"),LandBook.milkCapacity(row));
        wrap(g,label,36,top,240,1,INK,mx,my);
        wrap(g,reason==null?detail:reason,36,top+12,240,2,reason==null?GREEN:RED,mx,my);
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
        if (waiting!=null) wrap(g,tr("waiting"),13,45,286,2,INK,mx,my);
        else if (problem!=null) wrap(g,problem,13,45,286,14,RED,mx,my);
        else if (receipt!=null) {
            wrap(g,milk(LandBook.milkSpecies(seen)).copy().append(" · ").append(receipt),13,40,286,4,GREEN,mx,my);
            wrap(g,Component.literal(seen.getString("Estimate")),13,86,286,10,INK,mx,my);
        } else if (manager()) {
            if (rows(PENS).isEmpty()) wrap(g,tr("pen_empty"),13,45,286,12,INK,mx,my);
            else {
                var row=selected(PENS);
                var title=tr("pen_number",pen+1,rows(PENS).size());
                g.drawString(font,title,x+156-font.width(title)/2,y+41,INK,false);
                wrap(g,area(BlockPos.of(row.getLong("First")),BlockPos.of(row.getLong("Last"))),13,62,286,2,INK,mx,my);
                wrap(g,summary(row),13,85,286,3,INK,mx,my);
                boolean amount=approval==null && row.contains("Milk",Tag.TAG_INT);
                if (amount) wrap(g,tr("dairy_milk",row.getInt("Milk"),LandBook.milkCapacity(row)),13,120,286,1,INK,mx,my);
                wrap(g,approval==null?Component.literal(row.getString("Status")):tr("pen_stop_hint"),13,amount?132:120,286,approval==null?5:7,
                        approval==null?GREEN:RED,mx,my);
            }
        } else {
            wrap(g,area(first,last),13,39,286,2,INK,mx,my);
            if (approval!=null) {
                wrap(g,summary(seen),13,65,286,3,INK,mx,my);
                wrap(g,Component.literal(seen.getString("Estimate")),13,100,286,9,INK,mx,my);
            } else if (!roster.contains(WORKERS,Tag.TAG_LIST)) {
                wrap(g,Component.literal(roster.getString("Status")).append("\n").append(tr("pen_busy")),13,75,286,10,INK,mx,my);
            } else {
                choice(g,WORKERS,82,mx,my);
                choice(g,BARRELS,119,mx,my);
                wrap(g,tr("pen_hint"),13,154,286,4,INK,mx,my);
            }
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
