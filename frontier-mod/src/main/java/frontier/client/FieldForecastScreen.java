package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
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
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import static frontier.LandBook.Action.FIELD_FORECAST;

/** Forecasts are read-only and always refer to the parcel and map point selected on entry. */
final class FieldForecastScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final LandBookScreen parent;
    private final BlockPos center,pos;
    private final UUID parcel;
    private final long version;
    private static final int LINES=8;
    private int x,y,choice,ticks,page;
    private List<FormattedCharSequence> lines;
    private boolean waiting,failed,started;
    private CompoundTag seen,care;
    private Component message;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    FieldForecastScreen(LandBookScreen parent,BlockPos center,CompoundTag inspect) {
        super(tr("field_title"));
        this.parent=parent;
        this.center=center;
        care=inspect.getCompound("FieldCare");
        pos=BlockPos.of(care.getLong("Pos"));
        parcel=inspect.getUUID("Parcel");
        version=inspect.getLong("Version");
        failed=!care.getString("Reason").isBlank();
        message=Component.literal(care.getString("Reason"));
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        parent.resumeInspection();
        minecraft.setScreen(parent);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        if (!started && !failed) request(0);
        else buttons();
        started=true;
    }
    private void request(int crop) {
        if (waiting) return;
        choice=crop;waiting=true;ticks=page=0;
        var menu=getMenu();
        seen=menu.landPage();
        PacketDistributor.sendToServer(new LandBook.Request(menu.containerId,FIELD_FORECAST,center,
                pos,pos,parcel,version,choice));
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var result=getMenu().landPage();
        if (!waiting) {
            if (!failed && result!=seen) {
                failed=true;message=tr("field_changed");page=0;buttons();
            }
            return;
        }
        if (result==null || result==seen || !FIELD_FORECAST.name().equals(result.getString("Action"))) {
            if (++ticks<100) return;
            message=tr("timeout");failed=true;
        } else if (result.contains("Error")) {
            message=Component.literal(result.getString("Error"));failed=true;
        } else if (!result.getBoolean("Success") || !result.hasUUID("Parcel")
                || !parcel.equals(result.getUUID("Parcel")) || result.getLong("Version")!=version
                || !result.contains("Pos",Tag.TAG_LONG) || result.getLong("Pos")!=pos.asLong()
                || !result.contains("Choice",Tag.TAG_INT) || result.getInt("Choice")!=choice
                || result.getString("Forecast").isBlank()) {
            message=tr("field_changed");failed=true;
        } else {
            seen=result;
            care=result.getCompound("FieldCare");
            message=Component.literal(result.getString("Forecast"));failed=false;
        }
        waiting=false;buttons();
    }
    private void button(int left,int top,int width,Component text,Runnable task,boolean active) {
        addRenderableWidget(Button.builder(text,b->task.run()).bounds(x+left,y+top,width,18).build()).active=active;
    }
    private boolean canLocate() {
        return !waiting && !failed && seen!=null && seen==getMenu().landPage()
                && care.contains("Pos",Tag.TAG_LONG) && care.getLong("Pos")==pos.asLong()
                && care.getString("Reason").isBlank() && care.contains("Outlet",Tag.TAG_LONG);
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose,true);
        button(245,6,60,tr("refresh"),()->request(choice),!waiting);
        button(10,58,56,tr("field_cabbage"),()->request(0),!waiting && choice!=0);
        button(69,58,56,tr("field_carrot"),()->request(1),!waiting && choice!=1);
        button(128,58,56,tr("field_barley"),()->request(2),!waiting && choice!=2);
        button(187,58,56,tr("field_tomato"),()->request(3),!waiting && choice!=3);
        button(246,58,56,tr("field_pumpkin"),()->request(4),!waiting && choice!=4);
        button(10,177,177,tr("plant_title"),()->{
            if (canLocate()) minecraft.setScreen(new FieldPlantingScreen(parent,center,seen));
        },canLocate());
        button(190,177,112,tr("field_map"),()->{
            if (canLocate()) parent.showFieldOutlet(BlockPos.of(care.getLong("Outlet")));
        },canLocate());
        lines=font.split(waiting?tr("waiting"):message,286);
        page=Math.min(page,Math.max(0,(lines.size()-1)/LINES));
        if (lines.size()>LINES) {
            button(10,200,86,tr("device_previous"),()->{page--;buttons();},page>0);
            button(216,200,86,tr("device_next"),()->{page++;buttons();},(page+1)*LINES<lines.size());
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+80,x+305,y+174,0xffdac79e);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        g.drawString(font,tr("field_point",pos.toShortString()),x+12,y+33,INK,false);
        if (!failed && care.contains("Outlet",Tag.TAG_LONG))
            g.drawString(font,tr("field_outlet",BlockPos.of(care.getLong("Outlet")).toShortString(),
                    care.getInt("Beds")),x+12,y+45,GREEN,false);
        if (lines.size()>LINES) {
            var footer=tr("device_page",page+1,(lines.size()+LINES-1)/LINES);
            g.drawString(font,footer,x+156-font.width(footer)/2,y+205,INK,false);
        } else g.drawWordWrap(font,tr("field_hint"),x+12,y+200,288,INK);
        for (int i=0;i<LINES && page*LINES+i<lines.size();i++)
            g.drawString(font,lines.get(page*LINES+i),x+13,y+87+10*i,failed && !waiting?RED:INK,false);
    }
}
