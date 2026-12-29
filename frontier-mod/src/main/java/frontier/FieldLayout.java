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
    // North at the top. V faces south, | runs to the tank, . is a clear aisle.
    public enum Design {
        BED(".V.",".F.","..."),
        GARDEN("FFVFF",".....","FF.FF"),
        GRAIN(".FFF|FFF.","....|....",".FFF|FFF.","....V....",".FFF.FFF.",".........",".FFF.FFF."),
        INDUSTRIAL(".FFF|FFF.","....|....",".FFF|FFF.",".FFF|FFF.","....V....",".FFF.FFF.",".FFF.FFF.",".........",".FFF.FFF.");
        private final String[] rows;
        Design(String... rows) {this.rows=rows;}
    }

    private static final int SCALE=1<<14;
    public static boolean grain(int code) {
        return code>0 && valid(code) && Design.values()[(code-1)/8]==Design.GRAIN;
    }
    public static boolean valid(int code) {return code>=0 && code<=8*Design.values().length;}
    public static int code(int choice) {return choice>>>14;}
    public static int bounds(int choice) {return choice&(SCALE-1);}
    public static int pack(int code,int bounds) {
        require(valid(code) && bounds>=0 && bounds<SCALE,"Проверьте схему и влажность");
        return code*SCALE+bounds;
    }
    public static int code(Design design,int turns,boolean dry) {
        return 1+design.ordinal()*8+Math.floorMod(turns,4)+(dry?4:0);
    }

    public record Plan(int code,Design design,int turns,boolean dry,Direction facing,BlockPos anchor,
                       BlockPos first,BlockPos last,List<BlockPos> beds,List<BlockPos> paths,List<BlockPos> pipes) {
        public BlockPos valve() {return dry?LandBook.DRY_FIELD:anchor;}
        public boolean matches(long[] actual) {
            return actual.length==beds.size() && java.util.Arrays.stream(actual).distinct().count()==beds.size()
                    && java.util.Arrays.stream(actual).allMatch(p->beds.contains(BlockPos.of(p)));
        }
    }

    public static Plan place(int code,BlockPos anchor) {
        require(code>0 && valid(code),"Выберите схему поля");
        var design=Design.values()[(code-1)/8];
        int turns=(code-1)%4;
        boolean dry=((code-1)&4)!=0;
        var facing=Direction.SOUTH;
        for (int i=0;i<turns;i++) facing=facing.getClockWise();
        var rows=design.rows;
        int z0=0;
        while (rows[z0].indexOf('V')<0) z0++;
        int x0=rows[z0].indexOf('V');
        var beds=new ArrayList<BlockPos>();
        var paths=new ArrayList<BlockPos>();
        var pipes=new ArrayList<BlockPos>();
        var first=anchor;
        var last=anchor;
        for (int z=0;z<rows.length;z++) for (int x=0;x<rows[z].length();x++) {
            var p=anchor.relative(facing,z-z0).relative(facing.getCounterClockWise(),x-x0);
            first=new BlockPos(Math.min(first.getX(),p.getX()),anchor.getY(),Math.min(first.getZ(),p.getZ()));
            last=new BlockPos(Math.max(last.getX(),p.getX()),anchor.getY(),Math.max(last.getZ(),p.getZ()));
            switch (rows[z].charAt(x)) {
                case 'F' -> beds.add(p);
                case '|' -> (dry?paths:pipes).add(p);
                case 'V' -> {if (dry) paths.add(p);}
                default -> paths.add(p);
            }
        }
        return new Plan(code,design,turns,dry,facing,anchor,first,last,List.copyOf(beds),List.copyOf(paths),List.copyOf(pipes));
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
            case BED -> FieldGround.kind(state,"farmland");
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
        if (plan==null) return null;
        var level=c.level();
        for (var p:plan.beds) require(ready(level,Part.BED,p,plan.facing),"Вспашите грядку по схеме · "+p.toShortString());
        for (var p:plan.paths) require(ready(level,Part.PATH,p,plan.facing),
                "Нужен ровный проход и два свободных блока над ним · "+p.toShortString());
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
        return plan;
    }
}
