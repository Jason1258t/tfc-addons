package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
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
import net.neoforged.neoforge.network.PacketDistributor;

/** A device card never grants access by itself. A separate confirmation names the whole network. */
final class DeviceScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,BROWN=0xff684426,LINES=13;
    private record Row(FormattedCharSequence text,int color) {}
    private final LandBookScreen parent;
    private final CompoundTag device;
    private final List<List<Row>> pages=new ArrayList<>();
    private int x,y,page;
    private final CompoundTag inspected;
    private final LandBook.Request network,irrigation;
    private LandBook.Request selected;
    private boolean requested,waiting;
    private int ticks;
    private Component result;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    DeviceScreen(LandBookScreen parent,CompoundTag device) {
        super(tr("device_title"));
        this.parent=parent;
        this.device=device;
        this.inspected=parent.getMenu().landPage();
        network=LandBook.deviceRequest(getMenu().containerId,device,false);
        irrigation=LandBook.deviceRequest(getMenu().containerId,device,true);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (selected!=null && !requested) {selected=null;buttons();return;}
        parent.resumeDevice(requested);
    }

    private Component prompt() {
        var anchor=selected.last().toShortString();
        return switch (selected.action()) {
            case SET_IRRIGATION -> tr("tank_set_confirm",anchor);
            case CLEAR_IRRIGATION -> tr("tank_clear_confirm",anchor);
            case CONNECT_NETWORK -> tr("network_start",anchor);
            case DISCONNECT_NETWORK -> tr("network_stop",anchor);
            default -> throw new IllegalStateException();
        };
    }

    private void send() {
        if (selected==null || requested) return;
        requested=true;
        if (inspected!=getMenu().landPage()) {result=tr("network_stale");buttons();return;}
        waiting=true;
        PacketDistributor.sendToServer(selected);
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        if (!waiting) return;
        var reply=getMenu().landPage();
        if (reply!=null && reply!=inspected && selected.action().name().equals(reply.getString("Action"))) {
            waiting=false;
            if (reply.contains("Error")) result=Component.literal(reply.getString("Error"));
            else if (reply.getBoolean("Success") && reply.contains("Anchor")
                    && reply.getLong("Anchor")==device.getLong("Anchor"))
                result=switch (selected.action()) {
                    case SET_IRRIGATION -> tr("tank_set_done");
                    case CLEAR_IRRIGATION -> tr("tank_clear_done");
                    case CONNECT_NETWORK -> tr("network_on");
                    case DISCONNECT_NETWORK -> tr("network_off");
                    default -> throw new IllegalStateException();
                };
            else result=tr("network_stale");
            buttons();
        } else if (++ticks>=100) {
            waiting=false;
            result=tr("timeout");
            buttons();
        }
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        pages.clear();
        pages.add(new ArrayList<>());
        add(Component.literal(value("Name")),GREEN);
        if (!device.getString("Irrigation").isBlank()) add(Component.literal(value("Irrigation")),BROWN);
        if (device.contains("Access")) {
            add(Component.literal(value("Access")),BROWN);
            if (device.contains("Network")) add(Component.literal(value("Network")),INK);
            if (device.contains("Links") && device.getInt("Links")>=0) {
                boolean fs=device.getString("Id").startsWith("functionalstorage:");
                add(fs?tr("network_addresses",device.getInt("Links")):tr("network_sections",device.getInt("Links")),INK);
            }
        }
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
        if (requested) {
            if (!waiting) addRenderableWidget(Button.builder(tr("device_recheck"),
                    b->parent.reinspectDevice(selected.first())).bounds(x+10,y+201,292,18).build());
            return;
        }
        if (selected!=null) {
            addRenderableWidget(Button.builder(tr("supply_cancel"),b->onClose()).bounds(x+9,y+201,112,18).build());
            addRenderableWidget(Button.builder(tr("confirm"),b->send()).bounds(x+127,y+201,176,18).build());
            return;
        }
        if (network!=null) {
            var label=device.getBoolean("Enable")?tr("network_connect"):tr("network_disconnect");
            addRenderableWidget(Button.builder(label,b->{selected=network;buttons();}).bounds(x+205,y+6,100,18).build());
        }
        if (irrigation!=null) {
            var label=device.getBoolean("Dedicated")?tr("tank_clear"):tr("tank_set");
            addRenderableWidget(Button.builder(label,b->{selected=irrigation;buttons();}).bounds(x+164,y+30,141,18).build());
        }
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
        g.drawCenteredString(font,title,x+131,y+11,0xffffe8ba);
        String at=BlockPos.of(device.getLong("Pos")).toShortString();
        int center=selected==null && irrigation!=null?85:156;
        g.drawString(font,at,x+center-font.width(at)/2,y+35,INK,false);
        int top=y+53;
        if (selected!=null) {
            var note=!requested?prompt():waiting?tr("waiting"):result;
            for (var line:font.split(note,280)) {
                g.drawString(font,line,x+15,top,INK,false);
                top+=12;
            }
            return;
        }
        for (var row:pages.get(page)) {
            g.drawString(font,row.text(),x+13,top,row.color(),false);
            top+=11;
        }
        var footer=pages.size()>1?tr("device_page",page+1,pages.size()):tr("device_info");
        g.drawString(font,footer,x+156-font.width(footer)/2,y+206,BROWN,false);
    }
}
