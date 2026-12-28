package frontier;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * Live topology only. No inventory or capability queries, no tickets, no authorization.
 * Resolve again before acting. A Root and its count are a snapshot of one server-thread call.
 */
public final class StorageController {
    private static final String FS="com.buuz135.functionalstorage.block.tile.";
    private static final String VAULT="com.simibubi.create.content.logistics.vault.ItemVaultBlockEntity";
    private static final String TANK="com.simibubi.create.content.fluids.tank.FluidTankBlockEntity";
    private static final int MAX_SECTIONS=512;
    private static final int MAX_ADDRESSES=8192;

    private StorageController() {}

    public record Root(BlockPos pos,String block,BlockEntity entity,String kind,int links,Set<BlockPos> sections) {
        public Root { sections=Set.copyOf(sections); }
    }

    /** Saved FS address count or verified Create volume including the controller. Never stock. */
    public static int links(Root root) {
        return root==null ? -1 : root.links();
    }

    /** Only actual controllers. Better Fluids uses port/linked instead. */
    public static Optional<Root> at(ServerLevel level,BlockPos pos) {
        try {
            var target=loaded(level,pos);
            if (target==null) return Optional.empty();
            return Optional.ofNullable(switch (target.id()) {
                case "create:item_vault" -> create(level,target,VAULT,"Хранилище Create");
                case "create:fluid_tank" -> create(level,target,TANK,"Резервуар Create");
                default -> functional(level,target);
            });
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return Optional.empty();
        }
    }

    /** An individual Better Fluids anchor, never a global controller. */
    public static Optional<Root> port(ServerLevel level,BlockPos pos) {
        return IronSections.port(level,pos);
    }

    /** Only loaded Better Fluids sections proven reachable from origin, including origin. */
    public static Set<BlockPos> linked(ServerLevel level,BlockPos origin) {
        return IronSections.linked(level,origin,MAX_SECTIONS);
    }

    public static boolean connected(ServerLevel level,BlockPos first,BlockPos second) {
        return second!=null && linked(level,first).contains(second);
    }

    record Part(String id,BlockEntity entity,BlockState state) {
        BlockPos pos() { return entity.getBlockPos(); }
        Root root(String kind,int count) { return new Root(pos().immutable(),id,entity,kind,count,Set.of()); }
    }

    static Part loaded(ServerLevel level,BlockPos pos) {
        if (level==null || pos==null || !level.getServer().isSameThread() || !level.isInWorldBounds(pos)
                || !level.getWorldBorder().isWithinBounds(pos)) return null;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)) return null;
        // LevelChunk.getBlockEntity, even CHECK, can remove entities or promote pending NBT.
        var be=chunk.getBlockEntities().get(pos);
        if (be==null || be.isRemoved() || be.getLevel()!=level || !be.getBlockPos().equals(pos)) return null;
        var state=chunk.getBlockState(pos);
        if (be.getBlockState().getBlock()!=state.getBlock() || !be.getType().isValid(state)) return null;
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (be.getBlockState()!=state && !shellOnly(id,state,be.getBlockState())) return null;
        return new Part(id,be,state);
    }

    // LevelChunk.setBlockState runs onPlace (and thus nested assembly updates) before
    // assigning the OUTER state to the BE. Only shell properties may differ, never the axis.
    private static boolean shellOnly(String id,BlockState live,BlockState cached) {
        Set<String> shell=switch (id) {
            case "create:fluid_tank","better_fluids:iron_tank" -> Set.of("top","bottom","shape");
            case "create:item_vault" -> Set.of("large");
            default -> Set.of();
        };
        if (shell.isEmpty()) return false;
        for (var entry:live.getValues().entrySet()) {
            if (!shell.contains(entry.getKey().getName())
                    && !entry.getValue().equals(cached.getValues().get(entry.getKey()))) return false;
        }
        return true;
    }

    private static boolean flag(BlockState state,String name,boolean expected) {
        return state.getBlock().getStateDefinition().getProperty(name) instanceof BooleanProperty property
                && state.getValue(property)==expected;
    }

    static Field field(Class<?> type,String name) throws ReflectiveOperationException {
        var field=type.getDeclaredField(name);
        if (!field.trySetAccessible()) throw new IllegalAccessException(name);
        return field;
    }

    private static boolean controller(Part part) {
        if (part==null) return false;
        String type=part.entity().getClass().getName();
        return switch (part.id()) {
            case "functionalstorage:storage_controller" -> type.equals(FS+"DrawerControllerTile");
            case "functionalstorage:framed_storage_controller" -> type.equals(FS+"FramedDrawerControllerTile");
            default -> false;
        };
    }

    private static Root functional(ServerLevel level,Part selected) throws ReflectiveOperationException {
        var type=StorageCatalog.find(selected.id());
        if (type==null) return null;
        var loader=selected.entity().getClass().getClassLoader();
        Part main=selected;
        if (type!=StorageCatalog.CONTROLLER) {
            // Ender frequency and armory cabinet are not proof of a physical network.
            if (type!=StorageCatalog.EXTENSION && type!=StorageCatalog.DRAWER
                    && type!=StorageCatalog.FLUID_DRAWER && type!=StorageCatalog.COMPACT) return null;
            // Direct backing fields of the two trivial getters. Avoid resolving client-only
            // method signatures on Titanium tiles or walking the network via TileUtil.
            Class<?> tile=Class.forName(FS+"ControllableDrawerTile",false,loader);
            Object address=field(tile,"controllerPos").get(selected.entity());
            if (!(address instanceof BlockPos pos) || pos.equals(selected.pos())) return null;
            main=loaded(level,pos);
        }
        if (!controller(main)) return null;
        Class<?> tile=Class.forName(FS+"StorageControllerTile",false,loader);
        Object connections=field(tile,"connectedDrawers").get(main.entity());
        if (connections==null || !connections.getClass().getName()
                .equals("com.buuz135.functionalstorage.util.ConnectedDrawers")) return null;
        Object addresses=connections.getClass().getMethod("getConnectedDrawers").invoke(connections);
        if (!(addresses instanceof List<?> list)) return null;
        if (main!=selected && (list.size()>MAX_ADDRESSES || !list.contains(selected.pos().asLong()))) return null;
        return main.root("Контроллер Functional Storage",list.size());
    }

    private static Root create(ServerLevel level,Part selected,String expected,String kind)
            throws ReflectiveOperationException {
        Class<?> type=selected.entity().getClass();
        if (!expected.equals(type.getName())) return null;
        var controller=type.getMethod("getController");
        if (!(controller.invoke(selected.entity()) instanceof BlockPos origin)) return null;
        var main=loaded(level,origin);
        if (main==null || !main.id().equals(selected.id()) || main.entity().getClass()!=type) return null;
        var root=main.entity();
        var axisOf=type.getMethod("getMainConnectionAxis");
        var axis=(Direction.Axis)axisOf.invoke(root);
        if (axis==null || (axis==Direction.Axis.Y)!=expected.equals(TANK)) return null;
        int width=(int)type.getMethod("getWidth").invoke(root);
        int length=(int)type.getMethod("getHeight").invoke(root);
        if (width<1 || width>3 || width>(int)type.getMethod("getMaxWidth").invoke(root)
                || length<1 || length>MAX_SECTIONS/(width*width)
                || length>(int)type.getMethod("getMaxLength",Direction.Axis.class,int.class)
                        .invoke(root,axis,width)) return null;

        // Only a controller can form a new multiblock. An update on a member clears
        // the flag and returns without changing its link.
        if (field(type,"updateConnectivity").getBoolean(root)) return null;
        var last=type.getMethod("getLastKnownPos");
        var isController=type.getMethod("isController");
        var end=origin.offset((axis==Direction.Axis.X ? length : width)-1,
                (axis==Direction.Axis.Y ? length : width)-1,(axis==Direction.Axis.Z ? length : width)-1);
        var sections=new HashSet<BlockPos>();
        for (BlockPos pos:BlockPos.betweenClosed(origin,end)) {
            var section=loaded(level,pos);
            if (section==null || !section.id().equals(main.id())) return null;
            var be=section.entity();
            if (be.getClass()!=type || !pos.equals(last.invoke(be))
                    || axisOf.invoke(be)!=axis || !origin.equals(controller.invoke(be))
                    || (boolean)isController.invoke(be)!=pos.equals(origin)) return null;
            // Validate the actual chunk, not the BE's potentially stale copy of the shell.
            if (axis==Direction.Axis.Y) {
                if (!flag(section.state(),"bottom",pos.getY()==origin.getY())
                        || !flag(section.state(),"top",pos.getY()==end.getY())) return null;
            } else if (!flag(section.state(),"large",width>2)) return null;
            sections.add(pos.immutable());
        }
        if (!sections.contains(selected.pos()) || sections.size()!=width*width*length) return null;
        return new Root(main.pos().immutable(),main.id(),root,kind,sections.size(),sections);
    }
}
