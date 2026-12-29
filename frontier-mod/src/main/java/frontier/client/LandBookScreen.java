package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.FieldLayout;
import frontier.LandSurvey;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import static frontier.LandBook.*;
import static frontier.LandBook.Action.*;

/** The game keeps the original core menu open. A map pixel is a block at the displayed Y. */
public final class LandBookScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int PAPER=0xffeadbb5, INK=0xff312e26, WIDTH=312, HEIGHT=230, TILE=7;
    private static final int[] COLORS={0xff474c43,0xff81985e,0xffffcd64,0xffc28c54,0xffbd5750,
            0xffc497bc,0xff9273a5,0xff755044,0xffdbac65,0xffb0acaa,0xffd5bd52,0xff449ac0,
            0xffba6841,0xffc1baa3,0xff98603e,0xff916884,0xff8a8283};
    private final FactoriaCoreScreen parent;
    private final FactoriaCoreMenu menu;
    private int x,y,tab,staff,use,facing;
    private CompoundTag view=new CompoundTag(), seen, selection=new CompoundTag(), quote;
    private BlockPos center,a,b,nextBed;
    private record FieldOrigin(BlockPos center,BlockPos a,BlockPos b) {}
    private FieldOrigin fieldOrigin;
    private FieldLayoutMap layout;
    private boolean waiting, gallery, returningFromDevice;
    private int timer,fieldPage;
    private Action confirm;
    private String message="";
    private boolean failed;
    private static net.minecraft.network.chat.MutableComponent tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    public LandBookScreen(FactoriaCoreScreen parent) {
        super(tr("title"));
        this.parent=parent;
        this.menu=parent.getMenu();
        center=menu.corePos().below();
        seen=menu.landPage();
    }
    LandBookScreen penMap() {
        a=b=center=menu.corePos();
        return this;
    }
    void resumePen() {
        seen=menu.landPage();
        resetSelection();
        minecraft.setScreen(this);
    }
    LandBookScreen staffMap() {
        center=menu.corePos();
        tab=1;
        return this;
    }
    @Override public FactoriaCoreMenu getMenu(){return menu;}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){
        if (layout!=null) {
            layout=null;
            resetSelection();
            buttons();
            return;
        }
        if (gallery && !waiting) { dismissGallery();return; }
        minecraft.setScreen(parent);
    }
    private void dismissGallery() {
        gallery=false;
        resetSelection();
        request(READ);
    }
    @Override protected void init(){
        x=(width-WIDTH)/2;
        y=(height-HEIGHT)/2;
        gallery=false;
        if (tab==4) resetSelection();
        buttons();
        if (!waiting && !returningFromDevice) request(tab==3 && selection.contains("Warehouse")?PLAN:READ);
        returningFromDevice=false;
    }
    void pickWorkplace(BlockPos bed) {
        resetSelection();
        tab=3;
        center=a=b=nextBed=bed;
        minecraft.setScreen(this);
    }

    void resumeDevice(boolean requested) {
        // A network acknowledgement contains no map. Preserve the current draft and require
        // another inspection before offering a second change.
        if (requested) {
            seen=menu.landPage();
            selection=selection.copy();
            selection.remove("Device");
        }
        returningFromDevice=true;
        minecraft.setScreen(this);
    }
    void reinspectDevice(BlockPos pos) {
        // INSPECT may have moved A to a surveyed corner. Reopen this exact section.
        a=pos;
        resumeInspection();
        minecraft.setScreen(this);
    }
    private boolean hasDevice() {
        return tab==1 && selection==menu.landPage() && INSPECT.name().equals(selection.getString("Action"))
                && selection.contains("Device",Tag.TAG_COMPOUND)
                && selection.getCompound("Device").contains("Pos",Tag.TAG_LONG);
    }
    private void resetSelection(){
        fieldOrigin=null;
        selection=new CompoundTag();quote=null;confirm=null;message="";failed=false;
    }
    private int gx(){return x+8;}
    private int gy(){return y+29;}
    private BlockPos pos(double mx,double my) {
        if (mx<gx() || my<gy() || mx>=gx()+SIDE*TILE || my>=gy()+SIDE*TILE) return null;
        return center.offset((int)(mx-gx())/TILE-R,0,(int)(my-gy())/TILE-R);
    }
    @Override public boolean mouseClicked(double mx,double my,int key) {
        if (gallery) return super.mouseClicked(mx,my,key);
        BlockPos p=pos(mx,my);
        if (!waiting && p!=null && key<=1) {
            if (layout!=null) {
                if (key==0) preview(layout.plan.code(),p);
                return true;
            }
            fieldOrigin=null;
            if (key==1) {b=p;nextBed=null;} else a=p;
            confirm=null;quote=null;message="";failed=false;
            if (!selection.hasUUID("Finding") || tab!=1) selection=new CompoundTag();
            buttons();return true;
        }
        return super.mouseClicked(mx,my,key);
    }
    private CompoundTag worker(){
        var people=view.getList("Staff",Tag.TAG_COMPOUND);
        return people.isEmpty()?new CompoundTag():people.getCompound(Math.floorMod(staff,people.size()));
    }
    private boolean editing() {
        return tab==1 && selection.hasUUID("Finding");
    }
    private boolean hasOutline() {
        return editing() && view.hasUUID("Focus") && view.getUUID("Focus").equals(selection.getUUID("Finding"))
                && view.getLong("FocusVersion")==selection.getLong("Version") && view.getLong("Center")==center.asLong();
    }
    void submitWarehouse(CompoundTag card) {
        if (waiting || tab!=3 || selection!=menu.landPage() || card!=selection.getCompound("Warehouse")
                || a==null || a.asLong()!=card.getLong("Corner") || !card.hasUUID("Id")
                || card.getLong("Signature")==0 || card.getBoolean("Signed") && !card.getBoolean("Ready")) return;
        request(card.getBoolean("Signed")?ACCEPT_CANOPY:PERMIT_CANOPY);
    }
    void showFieldOutlet(BlockPos outlet) {
        var origin=new FieldOrigin(center,a,b);
        seen=menu.landPage();
        resetSelection();
        fieldOrigin=origin;
        center=a=b=outlet;
        request(READ);
        minecraft.setScreen(this);
    }
    private void returnToField() {
        center=fieldOrigin.center();a=fieldOrigin.a();b=fieldOrigin.b();
        resumeInspection();
    }
    void inspectAssignedField(long[] beds) {
        if (layout!=null) {
            layout=null;
            a=BlockPos.of(beds[0]);
            b=BlockPos.of(beds[beds.length-1]);
        } else if (java.util.Arrays.stream(beds).noneMatch(v->v==a.asLong())) a=BlockPos.of(beds[0]);
        resumeInspection();
    }
    void resumeSupply() {resumeInspection();}
    void resumeInspection() {
        seen=menu.landPage();
        resetSelection();
        request(INSPECT);
    }
    private void request(Action action) {
        if (waiting) return;
        if (action!=READ) fieldOrigin=null;
        if (action==READ && (selection.contains("Supply") || selection.contains("FieldCare"))) resetSelection();
        if (action==READ && tab==3 && selection.contains("Warehouse")) resetSelection();
        UUID id=NONE;
        long version=selection.getLong("Version");
        int choice=use;
        if (action==YARD) version=selection.contains("Issue")?selection.getInt("Issue")+1L:0;
        if (action==UPGRADE) {
            id=galleryToken(selection);
            if (!gallery || selection!=view || NONE.equals(id)) return;
        } else if (action==CARE_STOP) {
            var care=selection.getCompound("FieldCare");
            if (confirm!=CARE_STOP || selection!=menu.landPage() || !care.hasUUID("CareOrder")
                    || !care.contains("Pos",Tag.TAG_LONG) || care.getLong("Pos")!=a.asLong()) return;
            id=care.getUUID("CareOrder");
            choice=0;
        } else if (tab==4 && action==READ) resetSelection();
        if (action==PLAN || action==BOOK || action==WITHDRAW) {
            choice=facing;
            version=selection.contains("Issue")?selection.getInt("Issue")+1L:0;
            if (action==WITHDRAW) id=selection.getUUID("Booking");
        }
        if (action==PERMIT_CANOPY || action==ACCEPT_CANOPY) {
            var card=selection.getCompound("Warehouse");
            choice=facing;
            id=card.getUUID("Id");
            version=card.getLong("Signature");
        }
        if (action==REVISE) id=selection.getUUID("Finding");
        if (action==WALLET) id=worker().getUUID("Id");
        if (action==RECONCILE) id=selection.getUUID("OldOrder");
        if (action==DEMOLISH || action==FINISH || action==CANCEL) id=selection.getUUID("Parcel");
        if (action==QUOTE || action==START) {
            id=worker().getUUID("Id");
            if (action==START) { version=quote.getInt("Added");choice=quote.getInt("Budget"); }
        }
        if (action==ABORT || action==PAUSE || action==RESUME || action==APPROVE) id=view.getUUID("Project");
        confirm=null;
        waiting=true;
        timer=0;
        var first=a==null?center:a;
        if (action==READ && editing() && selection.contains("Anchor")) {
            id=selection.getUUID("Finding");
            first=BlockPos.of(selection.getLong("Anchor")); // The draft corners stay on the client.
        }
        PacketDistributor.sendToServer(new LandBook.Request(menu.containerId,action,center,
                first,action==CARE_STOP?first:b==null?center:b,id,version,choice));
        buttons();
    }
    @Override public void tick(){
        if (minecraft.player==null || minecraft.player.containerMenu!=menu) { minecraft.setScreen(null);return; }
        var result=menu.landPage();
        if (result==seen) {
            if (waiting && ++timer>=100) {
                if (gallery) {gallery=false;resetSelection();}
                waiting=false;message=tr("timeout").getString();failed=true;buttons();
            }
            return;
        }
        // ESC can leave a field reply ahead of the map reinspection.
        if (result!=null && (PEN_QUOTE.name().equals(result.getString("Action")) || PEN_ASSIGN.name().equals(result.getString("Action"))
                || PEN_STOP.name().equals(result.getString("Action")) || DAIRY_LIST.name().equals(result.getString("Action"))
                || DAIRY_STAFF.name().equals(result.getString("Action"))
                || DAIRY_OPEN.name().equals(result.getString("Action")) || DAIRY_HIRE.name().equals(result.getString("Action"))
                || MILK_LIST.name().equals(result.getString("Action")) || MILK_QUOTE.name().equals(result.getString("Action"))
                || MILK_ASSIGN.name().equals(result.getString("Action")) || MILK_CANCEL.name().equals(result.getString("Action"))
                || CHEESE_LIST.name().equals(result.getString("Action")) || CHEESE_QUOTE.name().equals(result.getString("Action"))
                || CHEESE_ASSIGN.name().equals(result.getString("Action")) || FIELD_FORECAST.name().equals(result.getString("Action"))
                || CARE_LIST.name().equals(result.getString("Action")) || CARE_QUOTE.name().equals(result.getString("Action"))
                || CARE_ASSIGN.name().equals(result.getString("Action")) || PLANT_QUOTE.name().equals(result.getString("Action"))
                || DRILL_QUOTE.name().equals(result.getString("Action")) || DRILL_ASSIGN.name().equals(result.getString("Action"))
                || BUILD_RETURN.name().equals(result.getString("Action")) || BUILD_QUOTE.name().equals(result.getString("Action")) || BUILD_ASSIGN.name().equals(result.getString("Action"))
                || HARVEST_STOP.name().equals(result.getString("Action")) || PLANT_ASSIGN.name().equals(result.getString("Action")))) {seen=result;return;}
        seen=result;
        if (result!=null && (CONNECT_NETWORK.name().equals(result.getString("Action"))
                || DISCONNECT_NETWORK.name().equals(result.getString("Action"))
                || SET_IRRIGATION.name().equals(result.getString("Action"))
                || CLEAR_IRRIGATION.name().equals(result.getString("Action")))) {
            // A late device reply must not fulfill a new map request.
            if (waiting) return;
            failed=result.contains("Error");
            message=result.getString(failed?"Error":"Message");
            buttons();
            return;
        }
        waiting=false;
        if (gallery) {gallery=false;resetSelection();}
        if (result==null) return;
        failed=result.contains("Error");
        if (CARE_STOP.name().equals(result.getString("Action"))) {
            resetSelection();
            failed=result.contains("Error") || !result.getBoolean("Success");
            message=failed?result.getString("Error"):tr("care_stopped").getString();
            buttons();
            return;
        }
        if (failed && "INSPECT".equals(result.getString("Action")) && result.contains("Supply",Tag.TAG_COMPOUND)) {
            selection=result;tab=1;
        } else if (failed && selection.contains("Supply")) selection=new CompoundTag();
        if (failed && tab==3 && selection.contains("Warehouse")) selection=new CompoundTag();
        message=result.getString(failed?"Error":"Message");
        quote=null;
        if (!failed) {
            view=result;
            if (a==null) {a=BlockPos.of(view.getLong("ProposedA")); b=BlockPos.of(view.getLong("ProposedB"));}
            if (fieldOrigin!=null && READ.name().equals(result.getString("Action"))) {
                var cells=view.getByteArray("Cells");
                // Only an active water parcel inside this settlement is marked as a water inlet.
                failed=view.getLong("Center")!=center.asLong() || cells.length!=SIDE*SIDE
                        || cells[R*SIDE+R]!=10+frontier.Territory.Kind.WATER.ordinal();
                message=(failed?tr("field_changed"):tr("field_mapped",center.toShortString())).getString();
            } else if (result.getString("Action").equals("INSPECT")) {
                selection=result;tab=1;fieldPage=0;
                var care=selection.getCompound("FieldCare");
                if (care.getBoolean("Dry")) message=tr("care_dry").getString();
                int code=care.getInt("Layout");
                if (code>0 && FieldLayout.valid(code))
                    message=FieldLayoutMap.name(FieldLayout.place(code,a).design()).getString()+" · "+message;
                if (!care.getString("Load").isBlank()) message+="\n"+care.getString("Load");
                if (!care.getString("Planting").isBlank()) message=care.getString("Planting")+"\n"+message;
                if (selection.hasUUID("Finding")) {
                    a=BlockPos.of(selection.getLong("First"));b=BlockPos.of(selection.getLong("Last"));
                    use=selection.getInt("Use");
                }
            } else if ("READ".equals(result.getString("Action")) && editing() && !hasOutline()) {
                resetSelection();
                message=tr("trace_changed").getString();
                failed=true;
            } else if (result.contains("Footprint")) {
                selection=result;
                if (result.getBoolean("Yard")) tab=4;
            } else if ("UPGRADE".equals(result.getString("Action"))) {
                selection=new CompoundTag();tab=0;
            }
            else if (result.contains("Budget")) quote=result;
            else if (result.hasUUID("Account")) {
                var people=view.getList("Staff",Tag.TAG_COMPOUND);
                for (int i=0;i<people.size();i++) if (result.getUUID("Account").equals(people.getCompound(i).getUUID("Id"))) staff=i;
                message=tr("wallet_summary",view.getLong("Wages"),view.getLong("Bonus"),view.getLong("Spent"),
                        view.getLong("Owed"),view.getLong("Balance"),view.getInt("Price")).getString();
            }
            else if (!result.getString("Action").equals("READ")) selection=new CompoundTag();
        }
        buttons();
    }
    private void move(int dx,int dy,int dz){
        fieldOrigin=null;
        center=center.offset(dx,dy,dz);
        if (layout!=null) layout=new FieldLayoutMap(FieldLayout.place(layout.plan.code(),layout.plan.anchor().offset(dx,dy,dz)));
        request(READ);
    }
    private void preview(int code,BlockPos point) {
        resetSelection();
        layout=new FieldLayoutMap(FieldLayout.place(code,point));
        // Keep the entire footprint visible even when the next design is larger or rotated.
        if (point.getY()!=center.getY() || layout.plan.first().getX()<center.getX()-R
                || layout.plan.last().getX()>center.getX()+R || layout.plan.first().getZ()<center.getZ()-R
                || layout.plan.last().getZ()>center.getZ()+R) {
            center=point;
            request(READ);
        } else buttons();
    }
    private void layoutButtons() {
        var plan=layout.plan;
        var designs=FieldLayout.Design.values();
        for (int by:new int[]{-1,1}) btn(by<0?164:282,29,21,Component.literal(by<0?"←":"→"),()->{
            var next=designs[Math.floorMod(plan.design().ordinal()+by,designs.length)];
            preview(FieldLayout.code(next,plan.turns(),plan.dry()),plan.anchor());
        });
        btn(164,74,139,tr(plan.design()==FieldLayout.Design.DRILL?"layout_reverse":"layout_rotate"),()->preview(FieldLayout.code(plan.design(),plan.turns()+1,plan.dry()),plan.anchor()));
        btn(164,94,139,plan.dry()?tr("layout_dry"):tr("layout_water"),()->{
            int next=FieldLayout.code(plan.design(),plan.turns(),!plan.dry());
            preview(next,FieldLayout.restore(next,plan.beds()).anchor());
        });
        if (!plan.dry()) btn(164,178,68,tr("build_open"),
                ()->minecraft.setScreen(new IrrigationScreen(this,plan,view)))
                .active=!waiting && view.getLong("Center")==center.asLong() && view.getBoolean("Working");
        btn(plan.dry()?164:235,178,plan.dry()?139:68,tr(plan.dry()?"layout_check":"layout_farmer"),()->minecraft.setScreen(new FieldCareScreen(this,a,b,plan)))
                .active=!waiting && view.getLong("Center")==center.asLong() && view.getBoolean("Working");
    }
    private Button btn(int left,int top,int w,Component label,Runnable task) {
        var button=addRenderableWidget(Button.builder(label,v->task.run()).bounds(x+left,y+top,w,17).build());
        button.active=!waiting;
        return button;
    }
    private void act(int row,String name,Action action,boolean ask) {
        boolean second=confirm==action;
        btn(164,96+row*19,139,tr(second?"confirm":name),()->{
            if (ask && !second) {
                confirm=action;
                message=action==START?tr("bonus_rule",quote.getInt("Budget")).getString():tr(name).getString()+"?";
                failed=false;buttons();
            }
            else request(action);
        });
    }
    private boolean fieldNotice() {
        return !waiting && !failed && confirm==null && tab==1 && selection==menu.landPage()
                && selection.contains("FieldCare",Tag.TAG_COMPOUND) && !message.isBlank();
    }
    private void buttons() {
        clearWidgets();
        if (gallery) {
            btn(9,201,96,tr("gallery_back"),this::dismissGallery);
            btn(111,201,192,waiting?tr("waiting"):tr("gallery_sign"),()->request(UPGRADE));
            return;
        }
        btn(7,6,47,tr("back"),this::onClose).active=true;
        if (layout==null && view.getBoolean("Working"))
            btn(55,6,44,tr("advance"),()->minecraft.setScreen(new AdvanceScreen(this)));
        btn(248,6,57,tr("refresh"),()->request(READ));
        String[] moves={"←","↑","↓","→","Y−","Y+"};
        int[][] delta={{-8,0,0},{0,0,-8},{0,0,8},{8,0,0},{0,-1,0},{0,1,0}};
        for (int i=0;i<6;i++) {
            var d=delta[i];
            btn(8+25*i,180,23,Component.literal(moves[i]),()->move(d[0],d[1],d[2]));
        }
        if (layout!=null) {layoutButtons();return;}
        if (a==null) return;
        for (int i=0;i<4;i++) {
            int target=i;
            int left=switch (i) {case 0->164;case 1->199;case 2->239;default->274;};
            int width=i==1?39:i==3?29:34;
            var button=btn(left,29,width,tr("tab"+i),()->{tab=target;resetSelection();buttons();});
            if (tab==i || (i>0 && (!view.getBoolean("Working") || view.getInt("Area")==0))) button.active=false;
        }
        if (tab==0) {
            if (view.getInt("Area")==0) {
                act(0,"preview",PREVIEW,false);
                if ("PREVIEW".equals(view.getString("Action"))
                        && a.asLong()==view.getLong("CornerA") && b.asLong()==view.getLong("CornerB"))
                    act(1,"found",FOUND,true);
                btn(164,134,139,tr("include_yard"),this::withYard);
            }
            else if (view.getBoolean("Working")) {
                act(0,"inspect",INSPECT,false);
                btn(164,115,94,tr("scan"),()->request(SCAN));
                btn(261,115,42,tr("pen_open"),()->{
                    confirm=null;
                    minecraft.setScreen(new PenScreen(this,a,b));
                }).setTooltip(Tooltip.create(tr("pen_bounds")));
                act(2,"road",ROAD,true);
            }
            boolean yard=view.getInt("Area")>0 && view.getBoolean("Working");
            if (yard) btn(251,172,52,tr("layout_title"),()->preview(FieldLayout.code(FieldLayout.Design.BED,0,false),a));
            if (yard) btn(164,172,84,tr("care_title"),()->{
                confirm=null;
                minecraft.setScreen(new FieldCareScreen(this,a,b,null));
            });
            if (yard) btn(237,153,66,tr("yard"),()->{
                resetSelection();
                var start=BlockPos.of(view.getLong("Shop"));var end=BlockPos.of(view.getLong("YardEnd"));
                center=new BlockPos((start.getX()+end.getX())/2,start.getY(),(start.getZ()+end.getZ())/2);
                request(YARD);
            });
            btn(164,153,yard?70:139,tr("home"),()->{
                resetSelection();a=BlockPos.of(view.getLong("ProposedA"));b=BlockPos.of(view.getLong("ProposedB"));
                center=menu.corePos().below();request(READ);
            });
        } else if (tab==1) {
            act(0,"inspect",INSPECT,false);
            if (hasDevice()) btn(164,181,139,tr("device_title"),()->{
                if (!hasDevice()) return;
                if (confirm!=null) {confirm=null;message="";}
                minecraft.setScreen(new DeviceScreen(this,selection.getCompound("Device")));
            });
            if (fieldOrigin!=null) btn(164,115,139,tr("field_return"),this::returnToField);
            else if (selection.hasUUID("Finding")) {
                btn(164,115,139,tr("use"+use),()->{
                    use=(use+1)%LandSurvey.Use.values().length;
                    confirm=null;message="";failed=false;buttons();
                });
                if (selection.contains("Anchor")) btn(164,153,139,tr("trace_jump"),()->{
                    center=BlockPos.of(selection.getLong("Anchor"));request(READ);
                });
                act(2,"revise",REVISE,true);
                if (selection.hasUUID("OldOrder")) act(3,"reconcile",RECONCILE,true);
                else act(3,"store",STORE,true);
            } else if (selection.getBoolean("Field")) {
                if (selection.hasUUID("Decree")) {
                    act(1,"finish",FINISH,true);act(2,"cancel",CANCEL,true);
                } else if (confirm==CARE_STOP) {
                    btn(164,134,139,tr("confirm"),()->request(CARE_STOP));
                    btn(164,172,139,tr("back"),this::resumeInspection);
                } else {
                    act(1,"demolish",DEMOLISH,true);
                    if (selection==menu.landPage() && selection.hasUUID("Parcel")
                            && selection.contains("FieldCare",Tag.TAG_COMPOUND)) {
                        var care=selection.getCompound("FieldCare");
                        if (care.hasUUID("CareOrder")) btn(164,172,81,tr("care_stop"),()->{
                            confirm=CARE_STOP;
                            message=tr("care_stop_hint").getString();
                            buttons();
                        });
                        if (!care.getBoolean("Dry")) btn(164,134,139,tr("field_title"),()->{
                            if (selection!=menu.landPage()) return;
                            confirm=null;
                            minecraft.setScreen(new FieldForecastScreen(this,center,selection));
                        });
                        var stop=LandBook.stopHarvest(menu.containerId,center,selection);
                        if (stop!=null && care.getLong("Pos")==a.asLong()) btn(164,153,139,tr("harvest_stop"),()->{
                            if (selection!=menu.landPage()) return;
                            confirm=null;
                            minecraft.setScreen(new FieldPlantingScreen(this,center,selection,stop));
                        });
                        else if (care.hasUUID("CareOrder")) btn(164,153,139,care.getInt("Layout")>=33?tr("drill_title"):tr("plant_title"),()->{
                            if (selection!=menu.landPage()) return;
                            confirm=null;
                            minecraft.setScreen(new FieldPlantingScreen(this,center,selection));
                        });
                    }
                    if (fieldNotice()) {
                        int pages=(font.split(Component.literal(message),293).size()+1)/2;
                        fieldPage=Math.min(fieldPage,pages-1);
                        if (pages>1) btn(249,172,54,Component.literal((fieldPage+1)+"/"+pages+" →"),()->{
                            fieldPage=(fieldPage+1)%pages;
                            buttons();
                        });
                    }
                }
            } else if (selection.hasUUID("OldOrder")) act(1,"reconcile",RECONCILE,true);
            else act(1,"store",STORE,true);
            if (selection==menu.landPage() && selection.contains("StaffWork",Tag.TAG_LONG)
                    && a.asLong()==selection.getLong("StaffWork") && !selection.hasUUID("Finding")
                    && !selection.hasUUID("OldOrder") && !selection.getBoolean("Field") && !selection.contains("Supply")) {
                var role=selection.getString("StaffRole");
                if (role.equals("chest") || role.equals("husbandry"))
                    btn(164,134,139,tr("staff_husbandry"),()->minecraft.setScreen(new KeeperScreen(this,a,0)));
                if (role.equals("chest") || role.equals("cheesemaker"))
                    btn(164,153,139,tr("staff_cheese"),()->minecraft.setScreen(new KeeperScreen(this,a,1)));
                if (role.equals("cook"))
                    btn(164,134,139,tr("staff_cook"),()->minecraft.setScreen(new KeeperScreen(this,a,2)));
            }
            if (selection.contains("Supply",Tag.TAG_COMPOUND) && !selection.hasUUID("Finding") && !selection.getBoolean("Field"))
                btn(164,134,139,tr("supply_bins"),()->{
                    confirm=null;
                    minecraft.setScreen(new WarehouseSupplyScreen(this,center,a,selection));
                });
        } else if (tab==4) {
            act(0,"yard_check",YARD,false);
            if (selection.getInt("Issues")>1) act(1,"next",YARD,false);
            if (selection==view && !NONE.equals(galleryToken(view)))
                btn(164,115,139,tr("gallery_review"),()->{gallery=true;buttons();});
        } else if (tab==3) {
            btn(164,96,139,tr("front",new String[]{"↑","→","↓","←"}[facing]),()->{
                facing=(facing+1)%4;resetSelection();buttons();
            });
            btn(164,115,75,tr("shed_plan"),()->request(PLAN));
            btn(242,115,61,Component.translatable("frontier.home.open"),()->{
                resetSelection();
                minecraft.setScreen(new HomeScreen(this,a,b,facing));
            });
            if (selection.contains("Warehouse")) {
                btn(164,134,139,tr("shed_card"),()->minecraft.setScreen(
                        new WarehouseScreen(this,selection.getCompound("Warehouse"))));
                if (selection.hasUUID("Booking")) act(3,"withdraw",WITHDRAW,true);
            } else if (selection.contains("Footprint")) {
                if (selection.getInt("Issues")==0) act(2,"book",BOOK,true);
                else {
                    if (selection.getInt("Issues")>1) act(2,"next",PLAN,false);
                    if (selection.hasUUID("Booking")) act(3,"withdraw",WITHDRAW,true);
                }
            }
        } else if (view.hasUUID("Project")) {
            switch (view.getString("Phase")) {
                case "READY" -> act(0,"approve",APPROVE,true);
                case "PAUSED","BLOCKED" -> act(0,"resume",RESUME,false);
                case "WALKING" -> act(0,"pause",PAUSE,false);
            }
            if (!view.getString("Phase").equals("CANCELLED")) act(1,"abort",ABORT,true);
            btn(164,134,139,tr("show"),()->{
                a=BlockPos.of(view.getLong("Low"));b=BlockPos.of(view.getLong("High"));
                center=a.above();request(READ);
            });
        } else if (worker().hasUUID("Id")) {
            btn(164,96,139,tr("worker",worker().getUUID("Id").toString().substring(0,6)),()->{
                staff++;quote=null;confirm=null;message="";buttons();
            });
            act(1,"quote",QUOTE,false);
            if (quote!=null) act(2,"fund",START,true);
            else act(2,"wallet",WALLET,false);
        }
    }
    private void withYard() {
        var start=BlockPos.of(view.getLong("Shop"));
        var end=BlockPos.of(view.getLong("YardEnd"));
        int ax=Math.min(Math.min(a.getX(),b.getX()),Math.min(start.getX(),end.getX()));
        int az=Math.min(Math.min(a.getZ(),b.getZ()),Math.min(start.getZ(),end.getZ()));
        int bx=Math.max(Math.max(a.getX(),b.getX()),Math.max(start.getX(),end.getX()));
        int bz=Math.max(Math.max(a.getZ(),b.getZ()),Math.max(start.getZ(),end.getZ()));
        a=new BlockPos(ax,start.getY(),az); b=new BlockPos(bx,start.getY(),bz);
        center=new BlockPos((start.getX()+end.getX())/2,start.getY(),(start.getZ()+end.getZ())/2);
        resetSelection();request(READ);
    }
    private void print(GuiGraphics g,Component text,int top,int color) {
        g.drawString(font,font.plainSubstrByWidth(text.getString(),139),x+164,y+top,color,false);
    }
    private static boolean between(int n,int a,int b){return n>=Math.min(a,b) && n<=Math.max(a,b);}
    private void drawMap(GuiGraphics g) {
        var cells=view.getByteArray("Cells");
        if (cells.length!=SIDE*SIDE || view.getLong("Center")!=center.asLong()) return;
        var low=BlockPos.of(view.getLong("Low"));var high=BlockPos.of(view.getLong("High"));
        var shop=BlockPos.of(view.getLong("Shop"));
        var shopEnd=BlockPos.of(view.getLong("ShopEnd"));
        var yard=BlockPos.of(view.getLong("YardEnd"));
        for (int i=0;i<cells.length;i++) {
            int px=gx()+i%SIDE*TILE, py=gy()+i/SIDE*TILE;
            var p=center.offset(i%SIDE-R,0,i/SIDE-R);
            int color=COLORS[cells[i]];
            if (view.hasUUID("Project") && between(p.getX(),low.getX(),high.getX())
                    && between(p.getZ(),low.getZ(),high.getZ())) color=0xffc89053;
            g.fill(px,py,px+TILE-1,py+TILE-1,color);
            if (tab==0 && view.getInt("Area")==0 && between(p.getX(),shop.getX(),yard.getX())
                    && between(p.getZ(),shop.getZ(),yard.getZ())) {
                boolean inside=between(p.getX(),shop.getX(),shopEnd.getX()) && between(p.getZ(),shop.getZ(),shopEnd.getZ());
                g.fill(px+2,py+2,px+4,py+4,inside?0xffffda4b:0xffaccbdb);
            }
            if (tab>=3) {
                var column=p.atY(0).asLong();
                if (selection.contains("Spot") && BlockPos.of(selection.getLong("Spot")).atY(0).equals(p.atY(0)))
                    g.fill(px-1,py-1,px+7,py+7,0xffffffff);
                if (marked("Footprint",column)) g.fill(px+1,py+1,px+5,py+5,0xffe6ecdc);
                if (marked("Overlaps",column)) {
                    g.fill(px,py,px+6,py+6,0xffa83321);
                    g.fill(px+2,py+1,px+4,py+5,-1);
                }
                if (tab==3 && b!=null && p.equals(b)) g.fill(px+1,py+2,px+5,py+6,0xff88e5fc);
                if (tab==3 && a!=null && p.atY(0).equals(a.atY(0))) g.fill(px,py,px+6,py+2,0xffffda4b);
                continue;
            }
            if (layout!=null) continue;
            if (a==null || !between(p.getX(),a.getX(),b.getX()) || !between(p.getZ(),a.getZ(),b.getZ())) continue;
            if (p.getX()==Math.min(a.getX(),b.getX())) g.fill(px,py,px+1,py+TILE,-1);
            if (p.getX()==Math.max(a.getX(),b.getX())) g.fill(px+5,py,px+6,py+TILE,-1);
            if (p.getZ()==Math.min(a.getZ(),b.getZ())) g.fill(px,py,px+TILE,py+1,-1);
            if (p.getZ()==Math.max(a.getZ(),b.getZ())) g.fill(px,py+5,px+TILE,py+6,-1);
            if ((p.getX()==a.getX() && p.getZ()==a.getZ()) || (p.getX()==b.getX() && p.getZ()==b.getZ()))
                g.fill(px+1,py+1,px+5,py+5,0xfffef5cb);
        }
        if (layout!=null) layout.overlay(g,minecraft.level,center,gx(),gy(),TILE,cells);
        if (!hasOutline()) return;
        var outline=view.getByteArray("Outline");
        if (outline.length!=cells.length) return;
        for (int i=0;i<outline.length;i++) if (outline[i]!=0) {
            int px=gx()+i%SIDE*TILE, py=gy()+i/SIDE*TILE;
            g.fill(px+1,py+1,px+5,py+5,0xff312e26);
            g.fill(px+2,py+2,px+4,py+4,outline[i]==2?0xffffe032:0xff81e6ff);
            // Keep each draft corner visible even on an original cell.
            var p=center.offset(i%SIDE-R,0,i/SIDE-R);
            if (p.atY(0).equals(a.atY(0)) || p.atY(0).equals(b.atY(0)))
                g.fill(px+4,py+4,px+6,py+6,0xfffef5cb);
        }
    }
    private boolean marked(String key,long column) {
        for (long value:selection.getLongArray(key)) if (value==column) return true;
        return false;
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+WIDTH+2,y+HEIGHT+2,0xff412c21);
        g.fill(x,y,x+WIDTH,y+HEIGHT,PAPER);
        g.fill(x+2,y+2,x+WIDTH-2,y+25,0xff394638);
        if (gallery) return;
        g.fill(x+6,y+27,x+156,y+177,0xff312e26);
        g.fill(x+6,y+200,x+306,y+224,0xffdac79e);
        drawMap(g);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        if (gallery) {
            g.drawCenteredString(font,tr("gallery_title"),x+156,y+10,0xffffe8ba);
            g.drawWordWrap(font,tr("gallery_intro"),x+10,y+30,292,INK);
            var slots=selection.getLongArray("Gallery");
            for (int i=0;i<slots.length;i++) {
                int top=y+55+i*14;
                if (i%2==0) g.fill(x+7,top-3,x+305,top+10,0xffdac79e);
                var name=i==0?tr("gallery_in"):i==1?tr("gallery_out"):tr("gallery_store",i-1);
                g.drawString(font,name,x+12,top,INK,false);
                String coords=BlockPos.of(slots[i]).toShortString();
                g.drawString(font,coords,x+299-font.width(coords),top,INK,false);
            }
            g.drawWordWrap(font,tr("gallery_rights"),x+10,y+171,292,0xff6a3821);
            return;
        }
        g.drawCenteredString(font,layout==null?tr("title"):tr("layout_header"),x+154,y+10,0xffffe8ba);
        if (layout!=null) layout.legend(g,font,x+164,y);
        else if (a!=null) {
            int area=view.getInt("Area"),limit=view.getInt("Limit"),reserved=view.getInt("Reserved");
            print(g,tr("area",area,limit,reserved),51,INK);
            print(g,tab==4?tr("yard"):Component.literal("A  "+a.toShortString()),63,INK);
            print(g,tab==4?tr("built",selection.getInt("Built")):Component.literal("B  "+b.toShortString()),74,INK);
            long count=(1L+Math.abs(a.getX()-b.getX()))*(1L+Math.abs(a.getZ()-b.getZ()));
            print(g,tab>=3?tr("floor",center.getY()):tr("selected",count,center.getY()),85,0xff655537);
            if (tab==3 && selection.contains("Warehouse")) {
                var card=selection.getCompound("Warehouse");
                print(g,card.getBoolean("Signed")?tr("shed_progress",card.getInt("Installed"))
                        :card.getBoolean("Started")?tr("shed_started"):tr("shed_held"),173,INK);
                print(g,tr("shed_faults",card.getList("Faults",Tag.TAG_COMPOUND).size()),184,INK);
            } else if (tab>=3 && selection.contains("Issue")) {
                print(g,tr("issue",selection.getInt("Issue")+1,selection.getInt("Issues")),173,0xff862823);
                print(g,tr("holder",selection.hasUUID("Holder")?selection.getUUID("Holder").toString().substring(0,8):"—"),184,INK);
            }
            if (tab==2 && view.hasUUID("Project")) {
                print(g,tr("progress",view.getInt("Visited"),view.getInt("Held")),157,INK);
                print(g,tr("paid_bonus",view.getInt("Bonus")),168,INK);
            } else if (tab==2 && quote!=null) {
                print(g,tr("cost",quote.getInt("Added"),quote.getInt("Budget")),157,INK);
                print(g,tr("route",BlockPos.of(worker().getLong("Work")).getY()),168,INK);
            }
            else if (tab==2 && !worker().hasUUID("Id")) {
                g.drawWordWrap(font,tr("hire"),x+164,y+102,139,INK);
            } else if (tab==2) print(g,Component.literal(BlockPos.of(worker().getLong("Work")).toShortString()),159,INK);
            if (tab==2 && !view.hasUUID("Project") && quote==null && worker().hasUUID("Id"))
                print(g,tr("earned",worker().getInt("Earned")),170,INK);
            int freeTop=hasDevice()?171:(fieldNotice() || selection.contains("FieldCare") || tab==0 && view.getBoolean("Working") && area>0)?190:184;
            if (tab<3 || !selection.contains("Issue")) print(g,tr("free",Math.max(0,limit-area-reserved)),freeTop,INK);
        }
        var p=pos(mx,my);
        var text=waiting?tr("waiting"):message.isEmpty()?tr("hint"):Component.literal(message);
        if (!waiting && !failed && confirm==null && hasOutline() && !selection.hasUUID("OldOrder"))
            text=tr("trace_hint");
        if (!waiting && message.isEmpty() && tab==2 && view.hasUUID("Project"))
            text=Component.literal(view.getString("Status")).append(" · ").append(
                    view.getBoolean("PerCorner")?tr("old_bonus"):tr("full_bonus"));
        if (!waiting && a!=null && message.isEmpty() && view.getInt("Area")==0) text=tr("first_hint");
        if (!waiting && message.isEmpty() && tab==3) text=nextBed!=null && nextBed.equals(b)
                ?Component.translatable("frontier.home.new_worker"):tr("plan_hint");
        if (!waiting && message.isEmpty() && view.getInt("Area")>0 && !view.getBoolean("Working")) text=tr("finish_post");
        if (layout!=null && !waiting && !failed) text=layout.plan.dry()?tr("layout_dry_hint"):tr("layout_hint");
        var lines=font.split(text,293);
        int offset=fieldNotice()?fieldPage*2:0;
        for (int i=0;i<2 && offset+i<lines.size();i++)
            g.drawString(font,lines.get(offset+i),x+10,y+203+10*i,failed?0xff862823:INK,false);
        if (p!=null && !waiting && view.getByteArray("Cells").length==SIDE*SIDE) {
            int i=(p.getZ()-center.getZ()+R)*SIDE+p.getX()-center.getX()+R;
            var tip=tr("cell"+view.getByteArray("Cells")[i]);
            if (layout!=null) {
                var cell=layout.tip(p,minecraft.level);
                if (cell!=null) tip.append(" · ").append(cell);
            }
            if (hasOutline()) {
                var outline=view.getByteArray("Outline");
                if (outline.length==SIDE*SIDE && outline[i]!=0)
                    tip.append(" · ").append(outline[i]==2?tr("trace_cell"):tr("trace_added"));
            }
            g.renderTooltip(font,tip.append(" · "+p.toShortString()),mx,my);
        }
    }
}
