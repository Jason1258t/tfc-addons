package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.FieldLayout;
import java.util.List;
import net.minecraft.util.FormattedCharSequence;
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

/** Pick from the accessible farms and installed valves. A review is separate from the signature. */
final class FieldCareScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,GREEN=0xff24522d,RED=0xff862823;
    private final LandBookScreen parent;
    private final BlockPos first,last;
    private final FieldLayout.Plan layout;
    private int page;
    private List<FormattedCharSequence> notes=List.of();
    private int x,y,farmer,valve,ticks;
    private LandBook.Moisture range=new LandBook.Moisture(0,100);
    private ListTag people=new ListTag();
    private long[] valves={};
    private CompoundTag seen,review;
    private LandBook.Request waiting;
    private Component problem;
    private boolean assigned,started;

    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    FieldCareScreen(LandBookScreen parent,BlockPos a,BlockPos b,FieldLayout.Plan layout) {
        super(tr("care_title"));
        this.parent=parent;
        this.layout=layout;
        first=layout==null?a:layout.first();
        last=layout==null?b:layout.last();
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {
        if (assigned) parent.inspectAssignedField(review.getLongArray("CareBeds"));
        minecraft.setScreen(parent);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        if (!started) refresh();
        else buttons();
        started=true;
    }
    private int code() {return layout==null?0:layout.code();}
    private boolean dry() {return valves[valve]==LandBook.DRY_FIELD.asLong();}
    private void refresh() {
        people=new ListTag();
        valves=new long[0];
        request(new LandBook.Request(getMenu().containerId,CARE_LIST,layout==null?first:layout.anchor(),first,last,
                LandBook.NONE,0,FieldLayout.pack(code(),0)));
    }
    private CompoundTag person() {return people.getCompound(farmer);}
    private void quote() {
        request(new LandBook.Request(getMenu().containerId,CARE_QUOTE,BlockPos.of(valves[valve]),first,last,
                person().getUUID("Id"),0,FieldLayout.pack(code(),range.pack())));
    }
    private void sign() {
        if (review==null || review!=getMenu().landPage() || assigned) return;
        var q=LandBook.careApproval(getMenu().containerId,review);
        if (q!=null) request(q);
    }
    private void request(LandBook.Request q) {
        if (waiting!=null) return;
        seen=getMenu().landPage();
        problem=null;review=null;waiting=q;ticks=page=0;
        PacketDistributor.sendToServer(q);
        buttons();
    }
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var page=getMenu().landPage();
        if (waiting==null) {
            if (review!=null && page!=review && !assigned) {
                review=null;problem=tr("field_changed");buttons();
            }
            return;
        }
        if (page==null || page==seen || !waiting.action().name().equals(page.getString("Action"))) {
            if (++ticks<100) return;
            problem=tr("timeout");
        } else if (page.contains("Error")) problem=Component.literal(page.getString("Error"));
        else if (!page.getBoolean("Success") || page.getLong("First")!=first.asLong()
                || page.getLong("Last")!=last.asLong() || page.getInt("Layout")!=code()) problem=tr("field_changed");
        else if (waiting.action()==CARE_LIST) {
            people=page.getList("Farmers",Tag.TAG_COMPOUND);
            farmer=valve=0;
            valves=person().getLongArray("Valves");
            if (people.isEmpty() || valves.length==0 || layout!=null && people.stream().map(CompoundTag.class::cast)
                    .anyMatch(row->!java.util.Arrays.equals(row.getLongArray("Valves"),new long[]{layout.valve().asLong()}))) {
                people=new ListTag();
                problem=tr("field_changed");
            }
        } else if (!page.hasUUID("Farmer") || !page.getUUID("Farmer").equals(waiting.id())
                || page.getLong("Work")!=person().getLong("Work") || page.getLong("Valve")!=valves[valve]
                || page.getInt("Bounds")!=FieldLayout.bounds(waiting.choice()) || !LandBook.careCoverage(page)
                || layout!=null && !layout.matches(page.getLongArray("CareBeds"))
                || waiting.action()==CARE_QUOTE
                && LandBook.careApproval(getMenu().containerId,page)==null) problem=tr("field_changed");
        else {
            review=page;
            assigned=waiting.action()==CARE_ASSIGN;
        }
        waiting=null;
        buttons();
    }
    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void cycle(int top,boolean chooseFarmer) {
        for (int by:new int[]{-1,1}) button(by<0?10:276,top,26,Component.literal(by<0?"←":"→"),()->{
            if (chooseFarmer) {
                farmer=Math.floorMod(farmer+by,people.size());
                valve=0;
                valves=person().getLongArray("Valves");
                buttons();
            } else valve=Math.floorMod(valve+by,valves.length);
        });
    }
    private void adjust(int top,boolean minimum) {
        int left=10;
        for (int by:LandBook.Moisture.STEPS) {
            if (by==1) left=228;
            button(left,top,36,Component.literal(by>0?"+"+by:String.valueOf(by)),()->range=range.move(minimum,by));
            left+=38;
        }
    }
    private void buttons() {
        clearWidgets();
        button(7,6,49,tr("back"),this::onClose);
        if (waiting!=null) return;
        if (assigned) {
            button(10,202,292,tr("care_field"),this::onClose);
            return;
        }
        button(245,6,60,tr("refresh"),this::refresh);
        if (problem!=null || review!=null) {
            if (!people.isEmpty() && valves.length>0)
                button(10,202,95,tr("advance_edit"),()->{review=null;problem=null;buttons();});
            if (review!=null) {
                boolean replace=review.contains("Previous",Tag.TAG_LONG);
                var notice=replace?tr("care_replace",BlockPos.of(review.getLong("Previous")).toShortString())
                        :dry()?tr("care_dry_spend"):tr("care_spend");
                notes=font.split(Component.empty().append(notice).append("\n").append(review.getString("Estimate")),286);
                if (notes.size()>9) {
                    if (page>0) button(10,179,86,tr("device_previous"),()->{page--;buttons();});
                    if ((page+1)*7<notes.size()) button(216,179,86,tr("device_next"),()->{page++;buttons();});
                }
                button(110,202,192,tr("care_sign"),this::sign);
            }
            return;
        }
        if (people.size()>1) cycle(57,true);
        if (valves.length>1) cycle(79,false);
        adjust(102,true);
        adjust(124,false);
        button(10,202,292,tr("care_quote"),this::quote);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+54,x+305,y+(review==null?99:89),0xffdac79e);
    }
    private void line(GuiGraphics g,int top,Component text) {
        g.drawString(font,text,x+156-font.width(text)/2,y+top,INK,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        if (layout==null) {
            line(g,32,Component.literal("A  "+first.toShortString()));
            line(g,43,Component.literal("B  "+last.toShortString()));
        } else {
            line(g,32,Component.empty().append(FieldLayoutMap.name(layout.design())).append(" · A  "+layout.anchor().toShortString()));
            line(g,43,tr("layout_size",last.getX()-first.getX()+1,last.getZ()-first.getZ()+1,layout.beds().size()));
        }
        if (waiting!=null || problem!=null) {
            g.drawWordWrap(font,waiting!=null?tr("waiting"):problem,x+12,y+62,288,waiting!=null?INK:RED);
            return;
        }
        var work=BlockPos.of(person().getLong("Work")).toShortString();
        var outlet=dry()?tr("care_dry"):tr("care_valve",BlockPos.of(valves[valve]).toShortString());
        if (review==null) {
            line(g,62,tr("care_worker",work));
            line(g,84,outlet);
            line(g,107,tr("care_low",range.low()));
            line(g,129,tr("care_high",range.high()));
            g.drawWordWrap(font,layout==null?tr("care_hint"):tr("layout_care"),x+12,y+151,288,INK);
            return;
        }
        line(g,56,tr("care_worker",work));
        line(g,67,outlet);
        line(g,78,tr("care_range",range.low(),range.high()));
        line(g,93,tr("care_coverage",review.getLongArray("CareBeds").length,review.getInt("Gaps"),review.getInt("Outside")));
        if (assigned) {
            g.drawWordWrap(font,dry()?tr("care_dry_done"):tr("care_done"),x+12,y+109,288,GREEN);
            return;
        }
        int count=notes.size()>9?7:9;
        if (notes.size()>9) line(g,184,tr("device_page",page+1,(notes.size()+6)/7));
        for (int i=0;i<count && page*count+i<notes.size();i++)
            g.drawString(font,notes.get(page*count+i),x+13,y+106+10*i,
                    review.contains("Previous",Tag.TAG_LONG)?RED:INK,false);
    }
}
