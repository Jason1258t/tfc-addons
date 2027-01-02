package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import java.util.ArrayList;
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
import net.neoforged.neoforge.network.PacketDistributor;
import static frontier.LandBook.Action.*;

/** Opening a vacancy and hiring its actual applicant require different signed offers. */
final class KeeperScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823,BROWN=0xff684426;
    private final MenuAccess<FactoriaCoreMenu> parent;
    private final Runnable back;
    private final String role;
    private final int choice;
    private final BlockPos center,target;
    private final UUID parcel;
    private final int bin;
    private int x,y,index,ticks;
    private boolean started;
    private CompoundTag seen;
    private LandBook.Action waiting;
    private Offer offer;
    private Row confirm;
    private Component error,tooltip;

    private record Row(BlockPos bed,String phase,String name,String reason,long signature) {
        boolean free() {return phase.equals("FREE");}
        boolean applicant() {return phase.equals("INVITED") && !name.isBlank();}
    }
    private record Offer(int wage,long treasury,long required,List<Row> rows,String message) {
        boolean funded() {return treasury>=required;}
        boolean allows(Row row) {
            return funded() && row.signature!=0 && (row.free() || row.applicant());
        }
    }

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    KeeperScreen(WarehouseSupplyScreen parent,BlockPos center,UUID parcel,int bin,BlockPos target) {
        super(tr("keeper_title",bin));
        this.parent=parent;
        back=parent::resumeDelivery;
        role="warehouse_keeper";
        choice=0;
        this.center=center;
        this.parcel=parcel;
        this.bin=bin;
        this.target=target;
    }
    KeeperScreen(LandBookScreen parent,BlockPos target,int choice) {
        super(switch (choice) {
            case 0 -> tr("staff_husbandry");
            case 1 -> tr("staff_cheese");
            case 2 -> tr("staff_cook");
            default -> throw new IllegalArgumentException();
        });
        this.parent=parent;
        back=()->parent.reinspectDevice(target);
        role=switch (choice) {case 0 -> "husbandry";case 1 -> "cheesemaker";default -> "cook";};
        this.choice=choice;
        this.center=this.target=target;
        parcel=LandBook.NONE;
        bin=0;
    }
    private boolean warehouse() {return role.equals("warehouse_keeper");}

    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (confirm!=null) {confirm=null;buttons();}
        else back.run();
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-226)/2;
        confirm=null;
        if (!started) {started=true;refresh();}
        else buttons();
    }

    private Offer read(CompoundTag page) {
        if (!page.getBoolean("Success") || page.contains("Error")
                || (warehouse()?!page.hasUUID("Parcel") || !page.getUUID("Parcel").equals(parcel):!role.equals(page.getString("Role")))
                || !page.contains("Pos",Tag.TAG_LONG) || page.getLong("Pos")!=target.asLong()
                || !page.contains("Wage",Tag.TAG_INT) || page.getInt("Wage")<=0
                || !page.contains("Treasury",Tag.TAG_LONG) || page.getLong("Treasury")< -1
                || !page.contains("Required",Tag.TAG_LONG) || page.getLong("Required")<0
                || !page.contains("Keepers",Tag.TAG_LIST)) return null;
        var entries=page.getList("Keepers",Tag.TAG_COMPOUND);
        var rows=new ArrayList<Row>();
        for (var entry:entries) {
            var n=(CompoundTag)entry;
            if (!n.contains("Bed",Tag.TAG_LONG) || !n.contains("Phase",Tag.TAG_STRING)
                    || entries.size()>1 && !"FREE".equals(n.getString("Phase"))) return null;
            rows.add(new Row(BlockPos.of(n.getLong("Bed")),n.getString("Phase"),n.getString("Name"),
                    n.getString("Reason"),n.contains("Signature",Tag.TAG_LONG)?n.getLong("Signature"):0));
        }
        return new Offer(page.getInt("Wage"),page.getLong("Treasury"),page.getLong("Required"),
                List.copyOf(rows),page.getString("Message"));
    }

    private Row row() {return offer==null || offer.rows.isEmpty()?null:offer.rows.get(index);}
    private void refresh() {send(warehouse()?KEEPER_LIST:DAIRY_STAFF,0);}
    private void send(LandBook.Action action,long signature) {
        if (waiting!=null) return;
        seen=getMenu().landPage();
        waiting=action;ticks=0;confirm=null;error=null;
        PacketDistributor.sendToServer(new LandBook.Request(getMenu().containerId,action,center,target,target,parcel,signature,choice));
        buttons();
    }
    private void fail(Component message) {
        waiting=null;confirm=null;offer=null;index=0;
        seen=getMenu().landPage();error=message;
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var page=getMenu().landPage();
        if (waiting==null) {
            if (page!=seen) fail(tr("keeper_changed"));
            return;
        }
        if (page==null || page==seen || !waiting.name().equals(page.getString("Action"))) {
            if (++ticks>=100) fail(tr("keeper_timeout"));
            return;
        }
        if (!page.getBoolean("Success") || page.contains("Error")) {
            var text=page.getString("Error");
            fail(text.isBlank()?tr("keeper_changed"):Component.literal(text));
            return;
        }
        var result=read(page);
        if (result==null) {fail(tr("keeper_changed"));return;}
        var old=row();
        waiting=null;seen=page;offer=result;index=0;
        if (old!=null) for (int i=0;i<offer.rows.size();i++) {
            if (old.bed.equals(offer.rows.get(i).bed)) {index=i;break;}
        }
        buttons();
    }

    private boolean current(Row selected) {
        if (waiting!=null || selected==null || selected!=row() || !offer.allows(selected)) return false;
        if (seen!=getMenu().landPage() || !offer.equals(read(seen))) {fail(tr("keeper_changed"));return false;}
        return true;
    }
    private void review(Row selected) {
        if (confirm==null && current(selected)) {confirm=selected;buttons();}
    }
    private void submit() {
        if (!current(confirm)) return;
        var action=warehouse()?(confirm.free()?KEEPER_OPEN:KEEPER_HIRE):(confirm.free()?DAIRY_OPEN:DAIRY_HIRE);
        send(action,confirm.signature);
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (confirm!=null) {
            button(12,200,136,tr("keeper_edit"),this::onClose);
            button(155,200,145,confirm.free()?tr("keeper_open"):tr("keeper_hire"),this::submit);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        var row=row();
        if (row==null) return;
        if (index>0) button(12,31,76,tr("device_previous"),()->{index--;buttons();});
        if (index+1<offer.rows.size()) button(224,31,76,tr("device_next"),()->{index++;buttons();});
        if (role.equals("cheesemaker") && row.phase.equals("HIRED")) button(12,200,136,tr("cheese_open"),()->{
            if (seen!=getMenu().landPage()) {fail(tr("keeper_changed"));return;}
            minecraft.setScreen(new CheeseScreen(this,target,row.name,parent instanceof LandBookScreen map?map.floorHint():null));
        });
        else if (offer.allows(row)) button(12,200,136,row.free()?tr("keeper_choose"):tr("keeper_review"),()->review(row));
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+228,0xff412c21);
        g.fill(x,y,x+312,y+226,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        if (offer!=null && waiting==null)
            g.fill(x+7,y+52,x+305,y+143,confirm==null?0xffdac79e:0xffffe8ba);
    }
    private Component heading(Row row) {
        if (confirm!=null) return confirm.free()?tr("keeper_check_open"):tr("keeper_check_hire");
        if (row==null) return tr("keeper_empty");
        return switch (row.phase) {
            case "FREE" -> tr("keeper_choice",index+1,offer.rows.size());
            case "WAITING" -> tr("keeper_waiting");
            case "INVITED" -> tr("keeper_invited");
            case "HIRED" -> warehouse()?tr("keeper_hired"):tr("staff_hired");
            default -> tr("keeper_held");
        };
    }
    private Component hint(Row row) {
        if (confirm!=null) {
            if (warehouse()) return confirm.free()?tr("keeper_bind",bin):tr("keeper_sign",confirm.name,offer.wage);
            return confirm.free()?tr("staff_bind",title):tr("staff_sign",confirm.name,offer.wage);
        }
        if (row==null) return tr("keeper_register");
        if (row.phase.equals("WAITING")) return tr("keeper_arrival");
        if (!row.reason.isBlank()) return Component.literal(row.reason);
        if (row.phase.equals("HIRED")) return switch(role) {
            case "husbandry" -> tr("staff_to_dairy");
            case "cheesemaker" -> tr("staff_work");
            case "cook" -> tr("staff_to_kitchen");
            default -> tr("keeper_work");
        };
        if (!offer.funded()) return offer.treasury<0?tr("keeper_missing"):tr("keeper_short",offer.required-offer.treasury);
        if (!offer.allows(row)) return tr("keeper_changed");
        return row.free()?tr("keeper_explain"):tr("keeper_verify");
    }
    private void wrap(GuiGraphics g,Component text,int top,int lines,int color,int mx,int my) {
        var parts=font.split(text,286);
        for (int i=0;i<Math.min(lines,parts.size());i++)
            g.drawString(font,parts.get(i),x+13,y+top+10*i,color,false);
        if (parts.size()>lines && mx>=x+10 && mx<=x+302 && my>=y+top && my<y+top+10*lines)
            tooltip=text;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        tooltip=null;
        if (waiting!=null) {wrap(g,tr("waiting"),96,2,INK,mx,my);return;}
        if (offer==null) {
            if (error!=null) wrap(g,error,54,14,RED,mx,my);
        } else {
            var row=row();
            var label=heading(row);
            g.drawString(font,label,x+156-font.width(label)/2,y+36,row==null || row.phase.equals("HELD")?RED:BROWN,false);
            wrap(g,role.equals("cook")?tr("staff_pot",target.toShortString()):tr("keeper_target",target.toShortString()),57,1,INK,mx,my);
            if (row!=null) {
                wrap(g,tr("keeper_bed",row.bed.toShortString()),69,1,INK,mx,my);
                if (!row.name.isBlank()) wrap(g,tr("keeper_name",row.name),81,2,GREEN,mx,my);
                else if (row.free()) wrap(g,tr("keeper_free"),81,1,GREEN,mx,my);
            }
            wrap(g,tr("keeper_wage",offer.wage),103,1,INK,mx,my);
            var funds=offer.treasury<0?tr("keeper_unavailable",offer.required):tr("keeper_reserve",offer.treasury,offer.required);
            wrap(g,funds,116,2,offer.funded()?GREEN:RED,mx,my);
            wrap(g,hint(row),149,3,INK,mx,my);
            if (confirm==null) {
                var text=row!=null && row.phase.equals("WAITING") && !row.reason.isBlank()?row.reason:offer.message;
                if (!text.isBlank()) wrap(g,Component.literal(text),180,2,BROWN,mx,my);
            }
        }
        if (tooltip!=null) g.renderTooltip(font,font.split(tooltip,220),mx,my);
    }
}
