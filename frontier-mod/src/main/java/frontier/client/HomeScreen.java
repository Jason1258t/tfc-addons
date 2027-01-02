package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.HomeRequest;
import frontier.HomePlan;
import frontier.MarketCatalog;
import frontier.VisitorRules;
import frontier.HomeRequest.Action;
import frontier.HomeRequest.View;
import frontier.WarehousePlan;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

/** A is the site or work chest. B marks the road end or a free bed when opening a job. */
final class HomeScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26, RED=0xff932d21, GREEN=0xff23542d;
    private static final List<Direction> FACES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);
    private final LandBookScreen parent;
    private HomeRequest draft,waiting;
    private View site=View.SITE;
    private final BlockPos marker;
    private BlockPos bed;
    private boolean pinned,choosingBuilder;
    private int length=HomePlan.MIN_ROAD;
    private CompoundTag seen,page=new CompoundTag();
    private Action confirm;
    private int x,y,age;
    private Component hover;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.home."+key,values);
    }
    HomeScreen(LandBookScreen parent,BlockPos a,BlockPos b,int facing) {
        super(tr("title"));
        this.parent=parent;
        marker=bed=b==null?a:b;
        draft=new HomeRequest(getMenu().containerId,View.SITE,a,marker,facing,0,0,Action.REVIEW,0);
    }
    @Override public FactoriaCoreMenu getMenu(){return parent.getMenu();}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override protected void init(){
        x=(width-312)/2;y=(height-230)/2;
        if (waiting==null) send(draft);
        else buttons();
    }

    private void send(HomeRequest q) {
        if (waiting!=null) return;
        seen=getMenu().landPage();
        waiting=q;age=0;confirm=null;
        buttons();
        PacketDistributor.sendToServer(q);
    }

    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var current=getMenu().landPage();
        if (waiting==null) {
            if (seen!=current) send(draft);
            return;
        }
        if (current!=null && current!=seen && current.getString("Action").equals("HOME_"+waiting.action().name())) {
            // The same index addresses conflicts, builders and tenants on different pages.
            // A completed site can arrive on the very review that was cycling builders.
            boolean reset=current.getBoolean("Success") && waiting.action()!=Action.REBIND
                    && (waiting.action()!=Action.REVIEW
                    || choosingBuilder && (current.getBoolean("Complete")
                    || current.contains("Builders") && waiting.index()!=current.getInt("BuilderIndex")));
            seen=current;
            if (waiting.action()!=Action.REVIEW && !current.getBoolean("Success")) {
                // Keep the reviewed address and bill, but never offer the consumed signature twice.
                page=page.copy();
                page.remove("Signature");
                page.remove("Next");
                page.putBoolean("Success",false);
                page.putString("Error",current.getString("Error"));
            } else page=current;
            waiting=null;
            if (reset) {
                var next=switch (draft.view()) {
                    case WITHDRAW -> View.STAFF;
                    case RELEASE, REHOUSE -> site;
                    default -> draft.view();
                };
                select(next,draft.facing(),draft.wood(),0);
            }
            else buttons();
        } else if (++age>120) {
            waiting=null;
            seen=current;
            page=new CompoundTag();
            page.putString("Error",Component.translatable("frontier.land.timeout").getString());
            buttons();
        }
    }

    private void select(View view,int facing,int wood,int index) {
        choosingBuilder=index!=0 && view!=View.STAFF && builders();
        BlockPos second=marker;
        if (view==View.STAFF || view==View.WITHDRAW) second=bed;
        else if (view.road() && !pinned)
            second=WarehousePlan.at(draft.a(),FACES.get(facing),2,0,-length);
        draft=new HomeRequest(draft.menu(),view,draft.a(),second,facing,wood,index,Action.REVIEW,0);
        send(draft);
    }
    private Button button(int left,int top,int width,Component text,Runnable run) {
        return addRenderableWidget(Button.builder(text,b->run.run()).bounds(x+left,y+top,width,17).build());
    }
    private Button action(Action action,int left,int width) {
        return button(left,204,width,tr(action==Action.OPEN?"open_job":action.name().toLowerCase(Locale.ROOT)),()->{confirm=action;buttons();});
    }
    private void road(int distance,boolean useMarker) {
        pinned=useMarker;
        length=distance;
        site=View.project(site.panes(),pinned || length!=HomePlan.MIN_ROAD);
        select(site,draft.facing(),draft.wood(),0);
    }

    /** A catalogue hint only. The visitor's remaining stock and the purchase belong to trade. */
    private Component glazing(boolean panes) {
        if (!panes) return tr("blocks_help");
        var help=tr("panes_help");
        var offers=MarketCatalog.bundled().plan(VisitorRules.ROLE_TRADER_SUPPLIER,0).lots();
        for (var lot:offers) if (!lot.buyback() && lot.result().item().equals("tfc:poured_glass")) {
            var coins=Component.empty();
            for (var payment:lot.payments()) {
                var id=ResourceLocation.tryParse(payment.item());
                if (id==null || !BuiltInRegistries.ITEM.containsKey(id)) return help;
                if (!coins.getSiblings().isEmpty()) coins.append(" + ");
                coins.append(payment.count()+" × ").append(BuiltInRegistries.ITEM.get(id).getDescription());
            }
            return tr("glass_lot",lot.result().count(),lot.price(),coins).copy().append("\n").append(help);
        }
        return help;
    }

    private boolean writingOff() {
        return Action.WRITE_OFF.name().equals(page.getString("Next"));
    }

    private boolean recovering() {
        return writingOff() || Action.RESTORE.name().equals(page.getString("Next"));
    }

    // Only the disputed shipment is lost. The bill also includes stock and future trips.
    private Component shipment() {
        int count=page.getInt("ShipmentCount");
        var item=ResourceLocation.tryParse(page.getString("ShipmentItem"));
        String phase=page.getString("ShipmentPhase");
        if (count<=0 || item==null || !BuiltInRegistries.ITEM.containsKey(item) || !page.hasUUID("ShipmentId")
                || !("CARRYING".equals(phase) || "RETURNING".equals(phase))) return null;
        return tr("write_off_batch",count,BuiltInRegistries.ITEM.get(item).getDescription());
    }

    private Component recoveryHint() {
        var address=BlockPos.of(page.getLong("Work")).toShortString();
        if (!writingOff()) return tr("restore_help",address);
        var batch=shipment();
        if (batch==null) return tr("write_off_stale");
        return batch.copy().append("\n").append(tr("write_off_help",page.getUUID("ShipmentId").toString().substring(0,8),address));
    }

    private boolean builders() {
        return draft.view()!=View.STAFF && page.hasUUID("Booking") && !page.getBoolean("Complete")
                && (page.getInt("Builders")>0 || recovering());
    }

    private String workerLabel(String field,boolean detail) {
        if (!page.hasUUID(field)) return "—";
        var id=page.getUUID(field).toString();
        String name=page.getString(field+"Name");
        String code=id.substring(0,detail?8:4);
        if (!detail && font.width(name)>47) name=font.plainSubstrByWidth(name,40)+"…";
        return name.isBlank()?id.substring(0,8):name+" · "+code;
    }

    private Component builderHint() {
        var hint=Component.empty();
        if (page.hasUUID("Current")) hint.append(tr("builder_current",workerLabel("Current",true))).append("\n");
        if (page.getInt("BuilderIndex")==0 && !page.hasUUID("Current")) hint.append(tr("builder_auto_help")).append("\n");
        if (page.hasUUID("Builder") && (!page.hasUUID("Current") || page.getInt("BuilderIndex")!=0))
            hint.append(tr("builder_selected",workerLabel("Builder",true))).append("\n");
        if (page.contains("BuilderWork")) hint.append(tr("workplace",BlockPos.of(page.getLong("BuilderWork")).toShortString())).append("\n");
        if (page.contains("Work")) hint.append(tr("store",BlockPos.of(page.getLong("Work")).toShortString())).append("\n");
        if (page.contains("Durability")) hint.append(tr("hammer_uses",page.getInt("Durability"))).append("\n");
        return hint.append(tr("builder_help"));
    }

    private void buttons() {
        clearWidgets();
        if (waiting!=null) return;
        if (confirm!=null) {
            // Keep confirmation outside the original button for destructive actions.
            boolean separate=confirm==Action.REBIND || confirm==Action.WRITE_OFF || confirm==Action.CLOSE_JOB || confirm==Action.RELEASE_HOME || confirm==Action.REHOUSE;
            button(separate?134:8,204,separate?170:120,tr("undo"),()->{confirm=null;buttons();});
            button(separate?8:134,204,separate?120:170,Component.translatable("frontier.land.confirm"),()->{
                if (seen!=getMenu().landPage()) send(draft);
                else send(draft.with(confirm,page.getLong("Signature")));
            });
            return;
        }
        if (page.getBoolean("SignedHome"))
            button(8,26,79,tr("decree"),()->select(View.RELEASE,draft.facing(),draft.wood(),0))
                    .setTooltip(Tooltip.create(tr("decree_help")));
        else button(8,26,79,tr("site"),()->select(site,draft.facing(),draft.wood(),0));
        button(90,26,98,tr("staff"),()->select(View.STAFF,draft.facing(),draft.wood(),0));
        button(191,26,113,Component.translatable("frontier.land.refresh"),()->send(draft));
        if (draft.view()!=View.STAFF && draft.view()!=View.WITHDRAW && draft.view()!=View.RELEASE && draft.view()!=View.REHOUSE && !page.hasUUID("Booking")) {
            int n=page.contains("Road")?page.getInt("Road"):length;
            button(8,124,19,tr("shorter"),()->road(n-1,false)).active=n>HomePlan.MIN_ROAD;
            button(29,124,101,tr(pinned?"road_auto":"road_mark"),()->road(n,!pinned))
                    .setTooltip(Tooltip.create(tr("road_hint")));
            button(132,124,19,tr("longer"),()->road(n+1,false)).active=n<HomePlan.MAX_ROAD;
            button(156,144,148,tr(site.panes()?"panes":"blocks"),()->{
                site=View.project(!site.panes(),site.road());
                select(site,draft.facing(),draft.wood(),0);
            }).setTooltip(Tooltip.create(glazing(site.panes())));
            button(8,144,72,tr("turn",List.of("↑","→","↓","←").get(draft.facing())),
                    ()->select(site,(draft.facing()+1)%4,draft.wood(),0));
            button(82,144,69,tr(draft.wood()==0?"oak":"birch"),
                    ()->select(site,draft.facing(),1-draft.wood(),0));
        }
        button(8,204,62,Component.translatable("frontier.land.back"),this::onClose);
        var free=page.getLongArray("FreeBeds");
        if (draft.view()==View.STAFF && page.getBoolean("Vacant"))
            button(8,111,144,tr("withdraw"),()->select(View.WITHDRAW,draft.facing(),draft.wood(),0));
        if (draft.view()==View.STAFF && page.getBoolean("ChooseRole")) {
            boolean artisan="artisan".equals(page.getString("Role"));
            button(8,111,144,tr(artisan?"role_artisan":"role_builder"),
                    ()->select(View.STAFF,draft.facing(),draft.wood(),artisan?0:1))
                    .setTooltip(Tooltip.create(tr("switch_role")));
        }
        if (free.length>0 && draft.view()==View.STAFF && !page.getBoolean("TreasurySelected")) {
            int index=-1;
            for (int i=0;i<free.length;i++) if (free[i]==bed.asLong()) index=i;
            int next=(index+1)%free.length;
            button(157,111,146,tr("free_bed",next+1,free.length),()->{
                bed=BlockPos.of(free[next]);
                select(View.STAFF,draft.facing(),draft.wood(),draft.index());
            }).setTooltip(Tooltip.create(tr("new_bed")));
        }
        if (!page.getBoolean("Success")) return;
        if (recovering()) {
            if (builders() && draft.index()==0 && page.getInt("BuilderIndex")==0 && page.hasUUID("Current")
                    && page.contains("Work",Tag.TAG_LONG) && page.getLong("Signature")!=0
                    && (!writingOff() || shipment()!=null))
                action(writingOff()?Action.WRITE_OFF:Action.RESTORE,167,137).setTooltip(Tooltip.create(recoveryHint()));
            return;
        }
        if (page.getBoolean("CanRehouse"))
            button(73,204,70,tr(page.getBoolean("Ask")?"ask":"relocate"),
                    ()->select(View.REHOUSE,draft.facing(),draft.wood(),0))
                    .setTooltip(Tooltip.create(tr(page.getBoolean("Ask")?"ask_help":"relocate_help")));
        if (page.hasUUID("Occupant") && free.length>0)
            button(147,204,157,tr("next_worker"),()->parent.pickWorkplace(BlockPos.of(free[0])))
                    .setTooltip(Tooltip.create(tr("new_bed")));
        if (builders()) {
            int index=page.getInt("BuilderIndex"),count=page.getInt("Builders");
            var pick=button(8,143,143,tr("builder_pick",index+1,count),
                    ()->select(draft.view(),draft.facing(),draft.wood(),(index+1)%count));
            pick.active=count>1;
            pick.setTooltip(Tooltip.create(builderHint()));
            if (index==0 && page.hasUUID("Current")) {
                if (page.getLong("Signature")!=0 && Action.RECALL.name().equals(page.getString("Next")))
                    action(Action.RECALL,167,137);
                boolean paused=page.getBoolean("Paused");
                var change=paused?Action.RESUME:Action.PAUSE;
                if (page.getLong("Signature")!=0 && change.name().equals(page.getString("Next"))
                        && page.getBoolean(paused?"CanResume":"CanPause")) action(change,167,137);
                return;
            }
        } else if (page.getInt("Choices")>1) {
            button(73,204,70,tr("next",page.getInt("Selected")+1,page.getInt("Choices")),
                    ()->select(draft.view(),draft.facing(),draft.wood(),page.getInt("Selected")+1));
        }
        if (page.getLong("Signature")==0) return;
        if (page.getBoolean("Cancel")) action(Action.CANCEL,73,91);
        for (var a:Action.values()) if (a!=Action.REVIEW && a.name().equals(page.getString("Next")))
            action(a,167,137);
    }

    private void line(GuiGraphics g,Component text,int left,int top,int limit,int color,int mx,int my) {
        var label=text.getString();
        if (font.width(label)>limit) {
            if (mx>=x+left && mx<x+left+limit && my>=y+top-2 && my<y+top+10) hover=text;
            label=font.plainSubstrByWidth(label,limit-8)+"…";
        }
        g.drawString(font,label,x+left,y+top,color,false);
    }

    private void drawing(GuiGraphics g) {
        var origin=BlockPos.of(page.getLong("Corner"));
        var front=FACES.get(page.getInt("Facing"));
        int road=page.getInt("Road");
        int span=road+6;
        int tile=Math.min(9,(front.getAxis()==Direction.Axis.Z?62:136)/span);
        var middle=WarehousePlan.at(origin,front,2,0,0);
        int dx=front.getStepX()*(road-3),dz=front.getStepZ()*(road-3);
        var conflicts=new HashSet<Long>();
        for (long cell:page.getLongArray("Conflicts")) conflicts.add(BlockPos.of(cell).atY(0).asLong());
        for (int d=-road-1;d<=4;d++) for (int i=0;i<5;i++) {
            if (d<0 && (i==0 || i==4) || d==-road-1 && i!=2) continue;
            var p=WarehousePlan.at(origin,front,i,0,d);
            int left=x+79+tile*(p.getX()-middle.getX())-tile*(dx+1)/2;
            int top=y+89+tile*(p.getZ()-middle.getZ())-tile*(dz+1)/2;
            int color=d==-road-1?GREEN:d==-road?0xff87542e:d<0?0xffba8644:i==2 && d==0?GREEN:i==1 && (d==2 || d==3)?0xff557999:
                    i==0 || i==4 || d==0 || d==4?0xff66452d:0xffe6c286;
            g.fill(left,top,left+tile-1,top+tile-1,conflicts.contains(p.atY(0).asLong())?RED:color);
        }
    }

    private void crew(GuiGraphics g,int mx,int my,int road) {
        boolean active=page.hasUUID("Current"),paused=page.getBoolean("Paused");
        int selected=page.getInt("BuilderIndex");
        var progress=page.contains("Durability")?tr("build_uses",page.getInt("Done"),page.getInt("Total"),page.getInt("Durability")):
                tr("builder_progress",page.getInt("Done"),page.getInt("Total"));
        var choice=active && selected==0?progress:
                tr(selected==0?"builder_auto":"builder_selected",workerLabel("Builder",false));
        var current=active?tr(paused?"builder_paused":"builder_current",workerLabel("Current",false)):
                tr("bed_at",BlockPos.of(page.getLong("Head")).toShortString());
        var store=page.contains("Work")?tr("store",BlockPos.of(page.getLong("Work")).toShortString()):tr("tools");
        if (writingOff()) {
            var batch=shipment();
            line(g,batch==null?tr("write_off_stale"):batch,8,128,295,RED,mx,my);
        } else {
            line(g,choice,8,128,143,active && page.contains("Durability") && page.getInt("Durability")==0?RED:GREEN,mx,my);
            line(g,current,157,129,145,paused?RED:INK,mx,my);
        }
        // The replacement must go at the original store, even if a different builder took over.
        if (recovering()) line(g,tr("restore_at",BlockPos.of(page.getLong("Work")).toShortString()),8,145,295,INK,mx,my);
        else {
            line(g,store,157,144,145,INK,mx,my);
            if (confirm!=null && page.contains("BuilderWork"))
                line(g,tr("workplace",BlockPos.of(page.getLong("BuilderWork")).toShortString()),8,145,143,INK,mx,my);
        }
        if (mx>=x+8 && mx<x+303 && my>=y+125 && my<y+159 && (recovering() || my<y+142 || mx>=x+156 || confirm!=null))
            hover=recovering()?recoveryHint():builderHint();
        if (mx>=x+8 && mx<x+151 && my>=y+58 && my<y+123)
            hover=tr("road_size",road).copy().append("\n").append(tr("end",BlockPos.of(page.getLong("End")).toShortString()))
                    .append("\n").append(tr("bed_at",BlockPos.of(page.getLong("Head")).toShortString()));
    }

    // Screen.render applies the background blur before its widgets. Draw the paper after that blur.
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {
        super.renderBackground(g,mx,my,delta);
        hover=null;
        g.fill(x,y,x+312,y+230,0xff573d2d);
        g.fill(x+3,y+22,x+309,y+227,0xffeadbb5);
        g.drawCenteredString(font,title,x+156,y+7,0xffffe8ba);
        if (waiting!=null) {
            g.drawCenteredString(font,Component.translatable("frontier.land.waiting"),x+156,y+100,INK);
            return;
        }
        boolean staff=draft.view()==View.STAFF || draft.view()==View.WITHDRAW;
        var point=page.contains("Corner")?BlockPos.of(page.getLong("Corner")):draft.a();
        line(g,Component.literal("A  "+point.toShortString()),9,47,145,INK,mx,my);
        if (draft.view()==View.REHOUSE) {
            if (page.contains("TargetBed")) {
                line(g,Component.literal(page.getString("Tenant")),157,47,145,INK,mx,my);
                line(g,tr("from_bed",BlockPos.of(page.getLong("Head")).toShortString()),10,65,291,INK,mx,my);
                line(g,tr("to_bed",BlockPos.of(page.getLong("TargetBed")).toShortString()),10,81,291,GREEN,mx,my);
                line(g,tr("workplace",BlockPos.of(page.getLong("JobSite")).toShortString()),10,97,291,INK,mx,my);
                g.drawWordWrap(font,tr(page.getBoolean("Ask")?"ask_help":"relocate_help"),x+10,y+114,291,INK);
            }
        } else if (draft.view()==View.WITHDRAW) {
            if (page.contains("JobBed"))
                line(g,tr("bed_at",BlockPos.of(page.getLong("JobBed")).toShortString()),157,47,145,INK,mx,my);
            g.drawWordWrap(font,tr("withdraw_help"),x+10,y+60,291,INK);
        } else if (staff) {
            line(g,Component.literal("Б  "+draft.b().toShortString()),157,47,145,INK,mx,my);
            var help=page.getBoolean("TreasurySelected")?"rebind_help":
                    "artisan".equals(page.getString("Role"))?"artisan_help":"instructions";
            g.drawWordWrap(font,tr(help),x+10,y+60,291,INK);
            g.drawWordWrap(font,Component.literal(page.getString("Funds")),x+10,y+135,291,GREEN);
        } else if (page.contains("Corner")) {
            drawing(g);
            line(g,tr(page.getBoolean("Second")?"yard":page.getBoolean("Yard")?"damaged":"post"),157,47,145,INK,mx,my);
            int top=61;
            for (var n:page.getList("Bill",Tag.TAG_COMPOUND)) {
                var t=(CompoundTag)n;
                var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse(t.getString("Item")));
                int shortage=t.getInt("Missing");
                boolean ledger=t.contains("Remaining");
                int remaining=t.getInt("Remaining"),total=t.getInt("Count");
                var label=Component.literal((ledger?remaining+"/":"")+total+" × ").append(item.getDescription());
                if (shortage>0) label=Component.literal("−"+shortage+"  ").append(label);
                int color=shortage>0?RED:t.getInt("Transit")>0?0xff805012:ledger && remaining==0?GREEN:INK;
                line(g,label,157,top,145,color,mx,my);
                if (mx>=x+157 && mx<x+302 && my>=y+top-1 && my<y+top+10) {
                    var detail=label.copy();
                    if (ledger) detail.append("\n").append(tr("stock_counts",remaining,total,t.getInt("Stock"),t.getInt("Transit"),shortage));
                    if (t.getString("Item").equals("minecraft:glass_pane") || t.getString("Item").equals("minecraft:glass"))
                        detail.append("\n").append(glazing(page.getBoolean("Panes")));
                    hover=detail;
                }
                top+=11;
            }
            int road=page.getInt("Road");
            if (!builders()) line(g,tr("bed_at",BlockPos.of(page.getLong("Head")).toShortString()),157,129,145,INK,mx,my);
            if (builders()) crew(g,mx,my,road);
            else if (page.hasUUID("Booking")) {
                var place=page.contains("JobSite")?tr("workplace",BlockPos.of(page.getLong("JobSite")).toShortString()):
                        page.contains("Work")?tr("chest",BlockPos.of(page.getLong("Work")).toShortString()):tr("tools");
                line(g,place,157,144,145,INK,mx,my);
                line(g,tr("end",BlockPos.of(page.getLong("End")).toShortString()),8,128,143,INK,mx,my);
                line(g,tr("road_size",road),8,145,143,INK,mx,my);
            } else if (mx>=x+8 && mx<x+151 && my>=y+58 && my<y+123) {
                hover=tr("road_size",road).copy().append("\n").append(tr("end",BlockPos.of(page.getLong("End")).toShortString()));
            }
        } else g.drawWordWrap(font,pinned?tr("road_hint"):tr("place"),x+10,y+65,290,INK);
        g.fill(x+7,y+164,x+305,y+200,0xffdac79e);
        boolean error=page.contains("Error");
        var status=confirm==null?Component.literal(page.getString(error?"Error":"Status")):
                tr("confirm_"+confirm.name().toLowerCase(Locale.ROOT)
                        +("artisan".equals(page.getString("Role")) && (confirm==Action.OPEN || confirm==Action.HIRE)?"_artisan":""));
        if (confirm==Action.RELEASE_HOME && !page.getBoolean("Complete")) status=tr("confirm_stop_home");
        if (confirm==null && !error && "BOOK".equals(page.getString("Next"))) {
            var title=tr("site_total",page.getInt("Total"),page.getInt("Road"));
            status=page.getBoolean("Panes")?title.copy().append(" ").append(tr("cut")):title;
        }
        var lines=font.split(status,288);
        for (int i=0;i<Math.min(lines.size(),3);i++)
            g.drawString(font,lines.get(i),x+12,y+168+i*10,error?RED:INK,false);
        if (lines.size()>3 && my>=y+164 && my<=y+200) hover=status;
    }

    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        super.render(g,mx,my,delta);
        if (hover!=null) g.renderTooltip(font,font.split(hover,225),mx,my);
    }
}
