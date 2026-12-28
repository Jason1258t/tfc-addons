package frontier.client;

import frontier.FactoriaCoreMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Read-only details of the block at INSPECT time, independent of land and delivery rights. */
final class DeviceScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,BROWN=0xff684426,LINES=13;
    private record Row(FormattedCharSequence text,int color) {}
    private final LandBookScreen parent;
    private final CompoundTag device;
    private final List<List<Row>> pages=new ArrayList<>();
    private int x,y,page;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    DeviceScreen(LandBookScreen parent,CompoundTag device) {
        super(tr("device_title"));
        this.parent=parent;
        this.device=device;
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {parent.resumeDevice();}
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) minecraft.setScreen(null);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        pages.clear();
        pages.add(new ArrayList<>());
        add(Component.literal(value("Name")),GREEN);
        add(tr("device_kind",value("Kind")),INK);
        add(tr("device_resource",value("Resource")),INK);
        add(tr("device_cooling",value("Cooling")),INK);
        add(tr("device_stage",value("Stage")),INK);
        add(tr("device_hint",value("Hint")),BROWN);
        add(tr("device_id",value("Id")),BROWN);
        page=Math.min(page,pages.size()-1);
        buttons();
    }
    private String value(String key) {
        String text=device.getString(key);
        return text.isBlank()?"—":text;
    }
    private void add(Component text,int color) {
        var lines=font.split(text,286);
        if (!pages.getLast().isEmpty() && pages.getLast().size()+lines.size()>LINES) pages.add(new ArrayList<>());
        for (var line:lines) {
            if (pages.getLast().size()==LINES) pages.add(new ArrayList<>());
            pages.getLast().add(new Row(line,color));
        }
    }
    private void buttons() {
        clearWidgets();
        addRenderableWidget(Button.builder(tr("back"),b->onClose()).bounds(x+7,y+6,49,18).build());
        if (page>0) addRenderableWidget(Button.builder(tr("device_previous"),b->{
            page--;buttons();
        }).bounds(x+10,y+201,86,18).build());
        if (page+1<pages.size()) addRenderableWidget(Button.builder(tr("device_next"),b->{
            page++;buttons();
        }).bounds(x+216,y+201,86,18).build());
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+31,x+305,y+47,0xffdac79e);
        g.fill(x+7,y+197,x+305,y+198,0xffbda783);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        String at=BlockPos.of(device.getLong("Pos")).toShortString();
        g.drawString(font,at,x+156-font.width(at)/2,y+35,INK,false);
        int top=y+53;
        for (var row:pages.get(page)) {
            g.drawString(font,row.text(),x+13,top,row.color(),false);
            top+=11;
        }
        var footer=pages.size()>1?tr("device_page",page+1,pages.size()):tr("device_info");
        g.drawString(font,footer,x+156-font.width(footer)/2,y+206,BROWN,false);
    }
}
