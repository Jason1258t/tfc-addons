package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.FieldLayout;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;

import static frontier.LandBook.Action.PLANT_ASSIGN;

/** One planting order sets the harvest count and optional grain preference. The current field and its grower stay linked. */
final class FieldPlantingScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823,LINES=8;
    private final LandBookScreen parent;
    private final BlockPos center,pos;
    private final CompoundTag field;
    private int x,y,cycles=1,ticks,page;
    private final LandBook.Request stop;
    private LandBook.Request preview,waiting;
    private CompoundTag seen,review;
    private Component problem;
    private boolean assigned,preferGrain,surplus;
    private final boolean grainField,drill;
    private List<FormattedCharSequence> lines;

    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }

    FieldPlantingScreen(LandBookScreen parent,BlockPos center,CompoundTag field) {
        this(parent,center,field,null);
    }

    FieldPlantingScreen(LandBookScreen parent,BlockPos center,CompoundTag field,LandBook.Request stop) {
        super(stop!=null?tr("harvest_stop"):field.getCompound("FieldCare").getInt("Layout")>=33?tr("drill_title"):tr("plant_title"));
        this.stop=stop;
        this.parent=parent;
        this.center=center;
        this.field=seen=field;
        var care=field.getCompound("FieldCare");
        pos=stop!=null?stop.first():BlockPos.of(care.getLong("Pos"));
        drill=care.getInt("Layout")>=33;
        grainField=care.getBoolean("GrainField");
        surplus=!care.contains("Surplus") || care.getBoolean("Surplus");
        preferGrain=grainField && care.getBoolean("PreferGrain");
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        parent.resumeInspection();
        minecraft.setScreen(parent);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        buttons();
    }

    private void send(LandBook.Request request) {
        if (waiting!=null) return;
        problem=null;page=ticks=0;
        if (request==null || seen!=getMenu().landPage()) {
            problem=tr("field_changed");review=null;
        } else {
            waiting=request;
            PacketDistributor.sendToServer(request);
        }
        buttons();
    }

    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var result=getMenu().landPage();
        if (waiting==null) {
            if (seen!=result && !assigned) {
                seen=result;problem=tr("field_changed");review=null;page=0;buttons();
            }
            return;
        }
        boolean signing=waiting.action()==PLANT_ASSIGN || waiting.action()==LandBook.Action.DRILL_ASSIGN;
        if (result==null || result==seen || !waiting.action().name().equals(result.getString("Action"))) {
            if (++ticks<100) return;
            problem=tr("timeout");
        } else if (result.contains("Error")) problem=Component.literal(result.getString("Error"));
        else if (stop!=null) {
            if (LandBook.harvestStopped(stop,result)) assigned=true;
            else problem=tr("field_changed");
        }
        else if (drill) {
            if (!LandBook.drillResult(preview,result,signing)
                    || signing && (review==null || result.getLong("Work")!=review.getLong("Work")
                        || result.getLong("First")!=review.getLong("First")
                        || !result.getString("Crop").equals(review.getString("Crop"))
                        || !result.getString("Heading").equals(review.getString("Heading"))))
                problem=tr("field_changed");
            else assigned=signing;
        }
        else if (!LandBook.plantResult(preview,result,signing)
                || result.getInt("Fields")<1 || result.getInt("Fields")>result.getInt("Beds")
                || signing && (review==null || result.getInt("Fields")!=review.getInt("Fields") || result.getLong("Work")!=review.getLong("Work")
                        || result.getInt("Beds")!=review.getInt("Beds"))) problem=tr("field_changed");
        else assigned=signing;
        seen=result;waiting=null;
        review=problem==null?result:null;
        buttons();
    }

    private void button(int left,int top,int width,Component caption,Runnable task,boolean active) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build()).active=active;
    }

    private Component body() {
        if (waiting!=null) return tr("waiting");
        if (problem!=null) return problem;
        if (stop!=null) return assigned?tr("harvest_stopped"):Component.empty().append(tr("harvest_stop_hint"))
                .append("\n").append(field.getCompound("FieldCare").getString("Planting"));
        if (drill && assigned) return review.getBoolean("Harvest")?tr("drill_harvesting"):tr("drill_started");
        if (assigned) return tr("plant_done",review.getInt("Fields"),review.getInt("Beds"),cycles);
        if (review!=null) return Component.literal(review.getString("Estimate"));
        String status=field.getCompound("FieldCare").getString("Planting");
        if (drill) {
            var care=field.getCompound("FieldCare");
            var first=BlockPos.of(care.getLong("DrillStart"));
            var heading=FieldLayout.place(care.getInt("Layout"),BlockPos.ZERO).heading();
            var text=Component.empty();
            if (!status.isBlank()) text.append(status+"\n");
            return text.append(tr("drill_hint",heading==net.minecraft.core.Direction.SOUTH?tr("drill_south"):tr("drill_north"),
                    first.above().toShortString(),first.above().relative(heading.getOpposite(),2).toShortString()));
        }
        String load=field.getCompound("FieldCare").getString("Load");
        var text=Component.empty();
        if (!status.isBlank()) text.append(status+"\n");
        if (!load.isBlank()) text.append(load+"\n");
        return text.append(tr("plant_hint",LandBook.PLANT_CYCLES));
    }

    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose,true);
        lines=font.split(body(),286);
        page=Math.min(page,Math.max(0,(lines.size()-1)/LINES));
        if (lines.size()>LINES) {
            button(10,175,86,tr("device_previous"),()->{page--;buttons();},page>0);
            button(216,175,86,tr("device_next"),()->{page++;buttons();},(page+1)*LINES<lines.size());
        }
        if (waiting!=null) return;
        if (assigned || stop!=null && problem!=null) {
            button(10,202,292,tr("care_field"),this::onClose,true);
        } else if (stop!=null) {
            button(10,202,292,tr("confirm"),()->send(stop),true);
        } else if (review!=null || problem!=null) {
            boolean cabbage=drill && review!=null && review.getBoolean("Harvest") && review.getString("Crop").equals("cabbage");
            button(10,202,cabbage?70:95,tr("advance_edit"),()->{review=null;problem=null;page=0;buttons();},true);
            if (cabbage) {
                boolean selling=review.getBoolean("Surplus");
                button(84,202,121,tr(selling?"plant_sell":"plant_store"),()->quoteDrill(true,!selling),true);
            }
            if (review!=null) button(cabbage?209:110,202,cabbage?93:192,drill?tr("confirm"):tr("plant_sign"),
                    ()->send(drill?LandBook.drillApproval(preview,review):LandBook.plantApproval(preview,review)),true);
        } else if (drill) {
            button(10,202,143,tr("drill_sow"),()->quoteDrill(false,false),true);
            button(159,202,143,tr("drill_reap"),()->quoteDrill(true,false),true);
        } else {
            button(12,51,43,Component.literal("−1"),()->{cycles--;buttons();},cycles>1);
            button(257,51,43,Component.literal("+1"),()->{cycles++;buttons();},cycles<LandBook.PLANT_CYCLES);
            button(10,202,grainField?101:144,tr(surplus?"plant_sell":"plant_store"),
                    ()->{surplus=!surplus;buttons();},true);
            if (grainField) button(114,202,93,tr(preferGrain?"plant_prefer":"plant_free"),
                    ()->{preferGrain=!preferGrain;buttons();},true);
            button(grainField?210:158,202,grainField?92:144,tr("plant_quote"),()->{
                preview=LandBook.plantQuote(getMenu().containerId,center,field,cycles,preferGrain,surplus);
                send(preview);
            },true);
        }
    }

    private void quoteDrill(boolean harvest,boolean sell) {
        preview=LandBook.drillQuote(getMenu().containerId,center,field,harvest,sell);
        send(preview);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+76,x+305,y+171,0xffdac79e);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        g.drawString(font,tr("field_point",pos.toShortString()),x+12,y+34,INK,false);
        if (stop!=null) {
            var delivered=tr("harvest_deliveries",field.getCompound("FieldCare").getInt("Harvests"));
            g.drawString(font,delivered,x+12,y+55,INK,false);
        } else if (review!=null) {
            var work=BlockPos.of(review.getLong("Work"));
            g.drawString(font,tr("care_worker",work.toShortString()),x+12,y+55,INK,false);
        } else {
            var value=drill?tr("drill_size"):tr("plant_cycles",cycles);
            g.drawString(font,value,x+156-font.width(value)/2,y+56,INK,false);
        }
        for (int i=0;i<LINES && page*LINES+i<lines.size();i++)
            g.drawString(font,lines.get(page*LINES+i),x+13,y+84+10*i,problem!=null?RED:assigned?GREEN:INK,false);
        if (lines.size()>LINES) {
            var footer=tr("device_page",page+1,(lines.size()+LINES-1)/LINES);
            g.drawString(font,footer,x+156-font.width(footer)/2,y+180,INK,false);
        }
    }
}
