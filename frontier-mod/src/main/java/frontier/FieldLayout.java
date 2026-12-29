package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static frontier.Territory.require;

/** The map and the server derive the same footprint from the outlet, design and quarter turn.
 * Only the beds and an optional valve are assigned. A layout never places blocks. */
public final class FieldLayout {
    private FieldLayout() {}
    // North at the top. V faces away from the pipe | that runs to the tank. A dot is a clear aisle.
    public enum Design {
        BED(".V.",".F.","..."),
        GARDEN("FFVFF",".....","FF.FF"),
        GRAIN(".FFF|FFF.","....|....",".FFF|FFF.","....V....",".FFF.FFF.",".........",".FFF.FFF."),
        INDUSTRIAL(".FFF|FFF.","....|....",".FFF|FFF.",".FFF|FFF.","....V....",".FFF.FFF.",".FFF.FFF.",".........",".FFF.FFF."),
        DRILL(".......",".......",".......",".FFF.V|",".FFF...",".......",".......",".......",".......");
        private final String[] rows;
        Design(String... rows) {this.rows=rows;}
    }

    // With no pipe or valve only the actual lane is needed. V is a walkable reference point.
    private static final String[] DRY_DRILL={".....",".....",".....",".FFF.",".FFF.","..V..",".....",".....","....."};
    private static final int FIRST_DRILL=33;
    private static final int SCALE=1<<14;
    public static boolean grain(int code) {
        return code>0 && valid(code) && Design.values()[(code-1)/8]==Design.GRAIN;
    }
    public static boolean valid(int code) {return code>=0 && code<FIRST_DRILL+4;}
    public static int code(int choice) {return choice>>>14;}
    public static int bounds(int choice) {return choice&(SCALE-1);}
    public static int pack(int code,int bounds) {
        require(valid(code) && bounds>=0 && bounds<SCALE,"Проверьте схему и влажность");
        return code*SCALE+bounds;
    }
    public static int code(Design design,int turns,boolean dry) {
        // Persisted 1..32 keep four quarter turns per mode. The drill only turns around.
        if (design==Design.DRILL) return FIRST_DRILL+(dry?2:0)+(Math.floorMod(turns,4)+1)%4/2;
        return 1+design.ordinal()*8+Math.floorMod(turns,4)+(dry?4:0);
    }

    public record Plan(int code,Design design,int turns,boolean dry,Direction facing,BlockPos anchor,
                       BlockPos first,BlockPos last,List<BlockPos> beds,List<BlockPos> paths,List<BlockPos> pipes) {
        public BlockPos valve() {return dry?LandBook.DRY_FIELD:anchor;}
        public Direction heading() {return design==Design.DRILL?facing.getCounterClockWise():facing;}
        public BlockPos drillStart() {
            if (design!=Design.DRILL) throw new IllegalStateException("Нет прохода сеялки");
            return beds.get(1);
        }
        public boolean serves(BlockPos work) {
            // The hitch and every corner visited by SowingLane.access must also be in FieldAccess range.
            return design!=Design.DRILL || SowingLane.inRange(drillStart(),work)
                    && paths.stream().filter(this::corridor).allMatch(p->p.above().distManhattan(work)<=46);
        }
        private boolean corridor(BlockPos p) {
            return design==Design.DRILL && Math.abs(p.getX()-drillStart().getX())<=2;
        }
        public boolean ready(Level level,Part part,BlockPos p) {
            if (!FieldLayout.ready(level,part,p,facing)) return false;
            if (!corridor(p)) return true;
            if (!SowingLane.headroom(level,p)) return false;
            if (part==Part.PATH) return level.getBlockState(p).isFaceSturdy(level,p,Direction.UP);
            // An existing planting can still receive care. The drill itself requires bare beds at start.
            return level.isEmptyBlock(p.above()) || FieldGround.kind(level.getBlockState(p.above()),"crop");
        }
        public boolean matches(long[] actual) {
            return actual.length==beds.size() && java.util.Arrays.stream(actual).distinct().count()==beds.size()
                    && java.util.Arrays.stream(actual).allMatch(p->beds.contains(BlockPos.of(p)));
        }
    }

    public static Plan place(int code,BlockPos anchor) {
        require(code>0 && valid(code),"Выберите схему поля");
        var design=Design.values()[(code-1)/8];
        boolean drill=design==Design.DRILL;
        int turns=drill?2*((code-FIRST_DRILL)&1):(code-1)%4;
        boolean dry=drill?code>=FIRST_DRILL+2:((code-1)&4)!=0;
        var forward=Direction.SOUTH;
        for (int i=0;i<turns;i++) forward=forward.getClockWise();
        var facing=drill?forward.getClockWise():forward;
        var rows=drill && dry?DRY_DRILL:design.rows;
        int z0=0;
        while (rows[z0].indexOf('V')<0) z0++;
        int x0=rows[z0].indexOf('V');
        var beds=new ArrayList<BlockPos>();
        var paths=new ArrayList<BlockPos>();
        var pipes=new ArrayList<BlockPos>();
        var first=anchor;
        var last=anchor;
        for (int z=0;z<rows.length;z++) for (int x=0;x<rows[z].length();x++) {
            var p=anchor.relative(forward,z-z0).relative(forward.getCounterClockWise(),x-x0);
            first=new BlockPos(Math.min(first.getX(),p.getX()),anchor.getY(),Math.min(first.getZ(),p.getZ()));
            last=new BlockPos(Math.max(last.getX(),p.getX()),anchor.getY(),Math.max(last.getZ(),p.getZ()));
            switch (rows[z].charAt(x)) {
                case 'F' -> beds.add(p);
                case '|' -> (dry?paths:pipes).add(p);
                case 'V' -> {if (dry) paths.add(p);}
                default -> paths.add(p);
            }
        }
        // SownStrip records mask bits from west to east on both passes.
        if (drill && forward==Direction.NORTH)
            for (int i=0;i<beds.size();i+=3) java.util.Collections.swap(beds,i,i+2);
        return new Plan(code,design,turns,dry,facing,anchor,first,last,List.copyOf(beds),List.copyOf(paths),List.copyOf(pipes));
    }

    /** Saved sites keep the exact beds, not the original map anchor or their traversal order. */
    public static Plan restore(int code,List<BlockPos> beds) {
        var template=place(code,BlockPos.ZERO);
        require(beds.size()==template.beds.size(),"Проверьте число грядок на схеме");
        var plan=place(code,corner(beds).subtract(corner(template.beds)));
        require(plan.matches(beds.stream().mapToLong(BlockPos::asLong).toArray()),"Расположение грядок не совпадает со схемой");
        return plan;
    }

    private static BlockPos corner(List<BlockPos> beds) {
        return new BlockPos(beds.stream().mapToInt(BlockPos::getX).min().orElseThrow(),beds.getFirst().getY(),
                beds.stream().mapToInt(BlockPos::getZ).min().orElseThrow());
    }

    /** Normalize from the northwest corner even for dry fields, whose quote has no physical outlet. */
    static Plan footprint(Request q) {
        int code=code(q.choice());
        if (code==0) return null;
        var plan=place(code,q.first().subtract(place(code,BlockPos.ZERO).first()));
        boolean listing=q.action()==LandBook.Action.CARE_LIST;
        require(q.first().equals(plan.first) && q.last().equals(plan.last)
                && (listing?bounds(q.choice())==0 && q.center().equals(plan.anchor):q.center().equals(plan.valve())),
                "Проверьте границы схемы и выбранный выпуск");
        return plan;
    }

    public enum Part {BED,PATH,VALVE,PIPE}

    /** Shared physical preview. The server verifies permission, the tank and each actual crop separately. */
    public static boolean ready(Level level,Part part,BlockPos p,Direction facing) {
        if (!level.isInWorldBounds(p) || !level.hasChunkAt(p)) return false;
        var state=level.getBlockState(p);
        return switch (part) {
            case BED -> FieldGround.kind(state,"farmland") || FieldGround.tillable(level,p);
            case VALVE -> state.is(Frontier.IRRIGATION_VALVE.get())
                    && state.getValue(BlockStateProperties.HORIZONTAL_FACING)==facing;
            case PIPE -> state.is(Frontier.IRRIGATION_PIPE.get())
                    && state.getValue(BlockStateProperties.HORIZONTAL_AXIS)==facing.getAxis();
            case PATH -> !FieldGround.kind(state,"farmland") && state.getFluidState().isEmpty()
                    && !state.hasBlockEntity() && state.isCollisionShapeFullBlock(level,p)
                    && level.isInWorldBounds(p.above(2)) && level.isEmptyBlock(p.above()) && level.isEmptyBlock(p.above(2));
        };
    }

    /** Called only after FieldCareBook has checked access, bounds and loaded chunks for the full rectangle. */
    static Plan check(Context c,Request q) {
        var plan=footprint(q);
        if (plan!=null) verify(c,plan);
        return plan;
    }

    static void verify(Context c,Plan plan) {
        var level=c.level();
        for (var p:plan.beds) require(plan.ready(level,Part.BED,p),
                (plan.design==Design.DRILL?"Проверьте землю и просвет сеялки · ":"Нужна пашня или свободная земля с опорой TFC · ")+p.toShortString());
        for (var p:plan.paths) {
            require(plan.ready(level,Part.PATH,p),(plan.corridor(p)?"Для сеялки нужен ровный проезд и три блока воздуха · "
                    :"Нужен ровный проход и два свободных блока над ним · ")+p.toShortString());
            if (plan.corridor(p)) SowingLane.checkMargin(level,c.town().id(),p);
        }
        if (!plan.dry) {
            require(ready(level,Part.VALVE,plan.anchor,plan.facing),
                    "Поставьте и разверните вентиль по схеме · "+plan.anchor.toShortString());
            for (var p:plan.pipes) require(ready(level,Part.PIPE,p,plan.facing),
                    "Проложите прямую поливную трубу по схеме · "+p.toShortString());
            if (!(level.getBlockEntity(plan.anchor) instanceof IrrigationValve valve) || valve.isRemoved())
                throw new IllegalArgumentException("Проверьте вентиль на схеме");
            var source=valve.tail(c).relative(valve.side());
            var tank=StorageNetworks.irrigation(c,source);
            require(tank.id()!=null,tank.reason()+" · "+source.toShortString());
        }
    }
}
