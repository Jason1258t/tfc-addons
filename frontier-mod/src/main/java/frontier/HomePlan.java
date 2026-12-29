package frontier;

import frontier.WarehousePlan.Cell;
import frontier.WarehousePlan.Preview;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import static frontier.Territory.require;

/** The origin is the first plank of the deck, in air on solid ground. Same axes as the canopy. */
public record HomePlan(BlockPos corner, Direction front, String wood, boolean panes, int road) {
    public static final int MIN_ROAD=3, MAX_ROAD=12;
    static final String VERSION="frontier:home/cottage_v1";
    static final String PANE_VERSION="frontier:home/cottage_panes_v1";
    public record Part(BlockPos pos,BlockState state) {}
    /** Click the given face of the neighbour. One item also pays for the second half of a bed or door. */
    public record Step(String item,List<Part> parts,Direction face) {}
    record Piece(BlockPos pos,String item,Direction face,Map<String,String> properties) {}

    public HomePlan(BlockPos corner,Direction front,String wood) {
        this(corner,front,wood,false);
    }

    public HomePlan(BlockPos corner,Direction front,String wood,boolean panes) {
        this(corner,front,wood,panes,MIN_ROAD);
    }

    /** B is the middle stair, one row before the free approach. Distances are measured from the threshold. */
    public static int roadTo(BlockPos corner,Direction front,BlockPos end) {
        require(corner!=null && front!=null && front.getAxis().isHorizontal(),"Выберите угол и сторону входа");
        require(end!=null,"Поставьте точку Б в центре последней ступени");
        var threshold=WarehousePlan.at(corner,front,2,0,0);
        require(end.getY()==threshold.getY(),"Точка Б должна быть на высоте настила · Y="+threshold.getY());
        var across=front.getClockWise().getAxis();
        require(end.get(across)==threshold.get(across),"Сместите точку Б на ось двери · "
                +(across==Direction.Axis.X?"X=":"Z=")+threshold.get(across));
        long length=((long)end.get(front.getAxis())-threshold.get(front.getAxis()))*front.getAxisDirection().getStep();
        require(length>0,"Перенесите точку Б перед входом");
        require(length>=MIN_ROAD && length<=MAX_ROAD,"От двери до точки Б нужно от 3 до 12 блоков");
        return (int)length;
    }

    public HomePlan {
        require(corner!=null && front!=null && front.getAxis().isHorizontal(),"Выберите угол и сторону входа");
        require(road>=MIN_ROAD && road<=MAX_ROAD,"Длина дороги от 3 до 12 блоков");
        corner=corner.immutable();
        require(wood!=null && wood.matches("[a-z][a-z0-9_]{0,47}"),"Выберите породу древесины");
    }

    private BlockPos at(int x,int y,int depth) { return WarehousePlan.at(corner,front,x,y,depth); }
    public BlockPos end() { return at(2,0,-road); }
    public BlockPos approach() { return at(2,0,-road-1); }
    public BlockPos entry() { return at(2,1,-1); }
    public BlockPos door() { return at(2,1,0); }
    public BlockPos room() { return at(2,1,3); }
    public BlockPos head() { return at(1,1,3); }

    List<Cell> layout() {
        var cells=new ArrayList<Cell>();
        int outside=-road-1;
        for (int d=outside;d<=4;d++) for (int x=0;x<5;x++) {
            if (d==outside && x!=2 || d<0 && (x==0 || x==4)) continue;
            for (int y=-1;y<=(d==outside?1:d<0?2:4);y++) {
                String label=y<0?"опора":d==outside?"подход":d<0?"дорога":y==0?"настил":y>=3?"крыша":
                        x==2 && d==0?"дверь":x==0 || x==4 || d==0 || d==4?"стена":
                        x==1 && d>=2?"койка":"проход в комнате";
                cells.add(new Cell(at(x,y,d),label));
            }
        }
        return List.copyOf(cells);
    }

    private String glass() { return panes?"minecraft:glass_pane":"minecraft:glass"; }
    private String boards() { return "tfc:wood/planks/"+wood; }
    private String logs() { return "tfc:wood/log/"+wood; }
    private String stairs() { return boards()+"_stairs"; }
    private String doors() { return "tfc:wood/door/"+wood; }

    private Piece board(int x,int y,int d,Direction face) {
        return new Piece(at(x,y,d),boards(),face,Map.of());
    }

    private Piece stair(int x,int y,int d,Direction facing) {
        return new Piece(at(x,y,d),stairs(),Direction.UP,Map.of("facing",facing.getSerializedName(),
                "half","bottom","shape","straight","waterlogged","false"));
    }

    /** Saved progress indexes this exact sequence. Never reorder v1. Roof beams span from the rear wall. */
    List<Piece> drawing() {
        var steps=new ArrayList<Piece>();
        var inward=front.getOpposite();
        var right=front.getClockWise();
        for (int d=4;d>-road;d--) for (int x=0;x<5;x++)
            if (d>=0 || x>0 && x<4) steps.add(board(x,0,d,Direction.UP));
        for (int x=1;x<=3;x++) steps.add(stair(x,0,-road,inward));
        steps.add(new Piece(at(1,1,2),"minecraft:white_bed",Direction.UP,
                Map.of("facing",inward.getSerializedName(),"part","foot","occupied","false")));
        for (int y=1;y<=2;y++) for (int d=4;d>=0;d--) for (int x=0;x<5;x++) {
            boolean side=x==0 || x==4, end=d==0 || d==4;
            if (!side && !end || d==0 && x==2) continue;
            if (side && end) steps.add(new Piece(at(x,y,d),logs(),Direction.UP,Map.of("axis","y","branch_direction","none")));
            else if (side && y==2 && (d==1 || d==3)) {
                if (!panes) steps.add(new Piece(at(x,y,d),glass(),Direction.UP,Map.of()));
            } else steps.add(board(x,y,d,Direction.UP));
        }
        // Panes connect on placement. Both jambs must already exist, including on the first saved window.
        if (panes) {
            var connections=Map.of(front.getSerializedName(),"true",inward.getSerializedName(),"true",
                    right.getSerializedName(),"false",right.getOpposite().getSerializedName(),"false","waterlogged","false");
            for (int d=3;d>=1;d-=2) for (int x=0;x<=4;x+=4)
                steps.add(new Piece(at(x,2,d),glass(),Direction.UP,connections));
        }
        for (int d=4;d>=0;d--) {
            steps.add(stair(0,3,d,right));
            for (int x=1;x<=3;x++) steps.add(board(x,3,d,d==4?Direction.UP:front));
            steps.add(stair(4,3,d,right.getOpposite()));
        }
        for (int d=4;d>=0;d--) {
            steps.add(stair(1,4,d,right));
            steps.add(board(2,4,d,Direction.UP));
            steps.add(stair(3,4,d,right.getOpposite()));
        }
        steps.add(new Piece(door(),doors(),Direction.UP,Map.of("facing",inward.getSerializedName(),
                "half","lower","hinge","left","open","true","powered","false")));
        return steps;
    }

    public Map<String,Integer> bill() {
        var bill=new LinkedHashMap<String,Integer>();
        for (var piece:drawing()) bill.merge(piece.item,1,Integer::sum);
        return Collections.unmodifiableMap(bill);
    }

    private static void material(Materials matrix,String example,String target) {
        var group=matrix.group(example);
        require(group.ids().contains(target) && BlockPalette.member(group.tag(),target)
                && BlockPalette.compatible(BlockPalette.block(example).defaultBlockState(),BlockPalette.block(target).defaultBlockState()),
                "Нет подходящего материала · "+target);
    }

    private void palette(ServerLevel level) {
        var matrix=BlockPalette.load(level);
        material(matrix,"tfc:wood/planks/oak",boards());
        material(matrix,"tfc:wood/log/oak",logs());
        material(matrix,"tfc:wood/planks/oak_stairs",stairs());
        material(matrix,"tfc:wood/door/oak",doors());
        material(matrix,glass(),glass());
        for (var item:bill().keySet()) {
            var block=BlockPalette.block(item);
            require(block.asItem() instanceof BlockItem i && i.getBlock()==block
                    && BuiltInRegistries.ITEM.getKey(i).toString().equals(item),"Нельзя установить · "+item);
        }
    }

    public List<Step> steps() {
        var steps=new ArrayList<Step>();
        for (var p:drawing()) {
            var state=BlockPalette.state(new Materials.State(p.item,p.properties,null));
            var first=new Part(p.pos,state);
            List<Part> parts;
            if (p.item.equals("minecraft:white_bed")) parts=List.of(first,new Part(head(),
                    state.setValue(BedBlock.PART,BedPart.HEAD)));
            else if (p.pos.equals(door())) parts=List.of(first,new Part(door().above(),
                    state.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER)));
            else parts=List.of(first);
            steps.add(new Step(p.item,parts,p.face));
        }
        return List.copyOf(steps);
    }

    public static Preview preview(ServerPlayer actor,BlockPos core,HomePlan plan) {
        var c=WarehousePlan.access(actor,core);
        plan.palette(c.level());
        return HomeSite.inspect(c,plan,null,0,false);
    }

    public static UUID reserve(ServerPlayer actor,BlockPos core,HomePlan plan) {
        var report=preview(actor,core,plan);
        require(report.clear(),report.summary());
        var c=WarehousePlan.access(actor,core);
        return Territory.get(c.level()).reserveHome(c.town().id(),actor.getUUID(),plan);
    }

    public static void cancel(ServerPlayer actor,BlockPos core,UUID id) {
        check(actor,core,id,0,true);
        Territory.get(actor.serverLevel()).cancelHome(id,actor.getUUID());
    }

    public static void check(ServerPlayer actor,BlockPos core,UUID id,int done) {
        check(actor,core,id,done,false);
    }

    private static void check(ServerPlayer actor,BlockPos core,UUID id,int done,boolean cancelling) {
        var c=WarehousePlan.access(actor,core);
        var land=Territory.get(c.level());
        var p=land.parcel(id);
        var plan=land.home(id);
        require(plan!=null && p.town().equals(c.town().id()) && p.owner().equals(actor.getUUID())
                && p.state()==Territory.State.RESERVED,"Нужна своя бронь дома в этом поселении");
        var report=HomeSite.inspect(c,plan,id,done,cancelling);
        require(report.clear(),report.summary());
    }

    public static void accept(ServerPlayer actor,BlockPos core,UUID id) {
        var land=Territory.get(actor.serverLevel());
        var order=land.homeOrder(id);
        require(order!=null,"Строитель не назначен");
        check(actor,core,id,order.total);
        land.acceptHome(id,actor.getUUID());
    }

    /** Physical condition only. Remains usable after the head enters the roster. */
    public boolean complete(ServerLevel level) { return HomeSite.complete(level,this); }

    CompoundTag save() {
        var n=new CompoundTag();
        n.putString("Drawing",panes?PANE_VERSION:VERSION);
        n.putLong("Corner",corner.asLong());
        n.putString("Front",front.name());
        n.putString("Wood",wood);
        if (road!=MIN_ROAD) n.putInt("Road",road);
        return n;
    }

    static HomePlan load(CompoundTag n,Territory.Parcel p) {
        var plan=new HomePlan(BlockPos.of(SettlementData.number(n,"Corner")),
                Direction.valueOf(n.getString("Front")),n.getString("Wood"),PANE_VERSION.equals(n.getString("Drawing")),
                n.contains("Road")?n.getInt("Road"):MIN_ROAD);
        var layout=plan.layout();
        require(plan.save().equals(n) && p.kind()==Territory.Kind.BUILDING && p.delegate()==null
                && p.owner().equals(p.operator()) && p.version()==(p.state()==Territory.State.ACTIVE?2:1)
                && layout.size()==p.cells().size() && layout.stream().allMatch(c->p.cells().contains(c.pos())),
                "Участок расходится с чертежом дома");
        return plan;
    }
}
