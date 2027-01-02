package frontier.devtest;

import frontier.StorageController;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Set;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable flat world only. Real blocks and native connection changes, no forged network data. */
@EventBusSubscriber(modid="frontier_devtest")
public final class StorageF16 {
    private static final String PREFIX="FRONTIER F16 ", TANK="create:fluid_tank";
    private static final BlockPos MID=SupplyTest.BASE.offset(20,6,9), LOW=MID.below(), HIGH=MID.above();
    private static NetworkBookF16 book;
    private static final BlockPos FS=MID.south(4), EXT=FS.east(), DRAWER=EXT.east();
    private static final BlockPos IRON=MID.east(4), PLATE=IRON.east(), COLD=MID.offset(64000,0,0);
    private static final int X=MID.getX()>>4,Z=MID.getZ()>>4;
    private static ServerLevel level;
    private static String outcome="IDLE";
    private static int ticks;
    private static boolean ticket;
    private static BlockEntity anchor;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f16-test").requires(src->src.hasPermission(4));
        for (String mode:new String[]{"start","book"}) cmd.then(Commands.literal(mode).executes(c->{
            if (!"IDLE".equals(outcome)) return 0;
            level=c.getSource().getServer().overworld();
            if (mode.equals("book")) book=new NetworkBookF16(level,MID);
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START"),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+outcome+" ticks="+ticks),false);
            return outcome.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static void require(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void place(BlockPos pos,String id) {
        var state=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState();
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state) && level.getBlockEntity(pos)!=null,
                "cannot place "+id+" at "+pos);
    }

    private static StorageController.Root root(BlockPos pos) {
        return StorageController.at(level,pos).orElseThrow(()->new AssertionError("no root "+pos+" "+level.getBlockEntity(pos)));
    }

    private static void traceTank(BlockPos pos) throws ReflectiveOperationException {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        var be=chunk==null?null:chunk.getBlockEntities().get(pos);
        if (be==null) {
            System.out.println(PREFIX+"no live tank "+pos+" loaded="+(chunk!=null));
            return;
        }
        var state=chunk.getBlockState(pos);
        var type=be.getClass();
        var pending=type.getDeclaredField("updateConnectivity");
        pending.setAccessible(true);
        System.out.println(PREFIX+"section "+pos+" ticks="+ticks+" live="+state+" cached="+be.getBlockState()
                +" valid="+be.getType().isValid(state)+" removed="+be.isRemoved()+" status="+chunk.getFullStatus()
                +" last="+type.getMethod("getLastKnownPos").invoke(be)+" pending="+pending.getBoolean(be)
                +" controller="+type.getMethod("getController").invoke(be)
                +" main="+type.getMethod("isController").invoke(be)
                +" axis="+type.getMethod("getMainConnectionAxis").invoke(be)
                +" size="+type.getMethod("getWidth").invoke(be)+"x"+type.getMethod("getHeight").invoke(be));
    }

    private static void tank(BlockPos origin,BlockPos... positions) throws ReflectiveOperationException {
        var expected=Set.of(positions);
        for (var pos:positions) traceTank(pos);
        for (var pos:positions) {
            var r=root(pos);
            require(r.pos().equals(origin) && r.entity()==level.getBlockEntity(origin) && r.block().equals(TANK)
                    && r.sections().equals(expected) && StorageController.links(r)==expected.size(),
                    "wrong tank at "+pos+" "+r);
        }
        if (expected.contains(MID)) require(level.getBlockEntity(MID)==anchor,"original section replaced");
        System.out.println(PREFIX+"tank "+origin+" sections="+expected.size()+" ticks="+ticks);
    }

    /** Same public action as the linking tool. Does not simulate holding a tool or granting rights. */
    private static void link(String action) throws Throwable {
        var mode=Class.forName("com.buuz135.functionalstorage.item.LinkingToolItem$ActionMode");
        var tile=Class.forName("com.buuz135.functionalstorage.block.tile.StorageControllerTile");
        var call=MethodHandles.lookup().findVirtual(tile,"addConnectedDrawers",
                MethodType.methodType(boolean.class,mode,BlockPos[].class)).asFixedArity();
        require((boolean)call.invoke(level.getBlockEntity(FS),mode.getField(action).get(null),new BlockPos[]{EXT,DRAWER}),
                "linking action "+action);
    }

    private static void drawers(boolean linked) {
        var controller=root(FS);
        require(controller.pos().equals(FS) && controller.entity()==level.getBlockEntity(FS)
                && StorageController.links(controller)==(linked?2:0) && controller.sections().isEmpty(),
                "controller "+controller);
        for (var p:Set.of(EXT,DRAWER)) {
            if (linked) require(root(p).entity()==controller.entity(),"link missing "+p);
            else require(StorageController.at(level,p).isEmpty(),"stale link "+p);
        }
    }

    private static void iron(boolean joined) {
        var port=StorageController.port(level,IRON).orElseThrow();
        require(port.entity()==level.getBlockEntity(IRON) && StorageController.links(port)==-1
                && StorageController.at(level,IRON).isEmpty(),"iron falsely assigned a controller");
        require(StorageController.linked(level,IRON).equals(joined?Set.of(IRON,PLATE):Set.of(IRON))
                && StorageController.connected(level,PLATE,IRON)==joined,"iron joined="+joined);
    }

    private static void toggle() throws ReflectiveOperationException {
        var be=level.getBlockEntity(IRON);
        var method=be.getClass().getDeclaredMethod("toggleConnections");
        method.setAccessible(true);
        method.invoke(be);
    }

    private static boolean unloaded() {
        return level.getChunkSource().getChunkNow(COLD.getX()>>4,COLD.getZ()>>4)==null;
    }

    private static void step() throws Throwable {
        switch (ticks) {
            case 1 -> {
                if (book!=null) book.force();
                else ticket=level.setChunkForced(X,Z,true);
            }
            case 60 -> {
                if (book!=null) book.post();
                for (var pos:BlockPos.betweenClosed(MID.offset(-1,-2,-1),MID.offset(6,2,5)))
                    require(level.isEmptyBlock(pos) && level.getBlockEntity(pos)==null,"occupied fixture "+pos);
                require(unloaded() && StorageController.at(level,COLD).isEmpty()
                        && StorageController.port(level,COLD).isEmpty() && StorageController.linked(level,COLD).isEmpty()
                        && unloaded(),"unloaded position");
                place(MID,TANK);
                anchor=level.getBlockEntity(MID);
                place(FS,"functionalstorage:storage_controller");
                place(EXT,"functionalstorage:controller_extension");
                place(DRAWER,"functionalstorage:oak_1");
                place(IRON,"better_fluids:iron_tank");
                place(PLATE,"better_fluids:iron_tank_plate");
            }
            case 80 -> {
                tank(MID,MID);
                if (book!=null) {
                    book.scan();
                    for (var p:new BlockPos[]{MID,FS,IRON}) book.connect(p);
                    book.live(PLATE,IRON);
                }
                place(HIGH,TANK);
                drawers(false);
                link("ADD");
                iron(true);
                toggle();
            }
            case 100 -> {
                tank(MID,MID,HIGH);
                if (book!=null) {
                    book.scan();
                    book.live(HIGH,MID);
                    book.live(DRAWER,FS);
                    book.live(EXT,FS);
                    book.blocked(PLATE);
                }
                place(LOW,TANK);
                drawers(true);
                link("REMOVE");
                iron(false);
                toggle();
            }
            case 120 -> {
                tank(LOW,LOW,MID,HIGH);
                if (book!=null) {
                    book.scan();
                    book.live(LOW,MID);
                    book.blocked(DRAWER);
                    book.live(PLATE,IRON);
                    book.revoke(PLATE,IRON);
                    book.revoke(FS,FS);
                }
                drawers(false);
                iron(true);
                require(level.removeBlock(MID,false),"cannot split");
            }
            case 140 -> {
                tank(LOW,LOW);
                tank(HIGH,HIGH);
                require(StorageController.at(level,MID).isEmpty() && unloaded(),"stale section or chunk loaded");
                outcome="PASS create=1-2-3-split moved=true fs=0-2-0 iron=joined-cut-joined unloaded=true";
                if (book!=null) {
                    book.blocked(HIGH);
                    book.blocked(LOW);
                    book.revoke(MID,MID);
                    book.removedAndRevoked(MID);
                    outcome+=" book=3 replay=blocked revoked=3";
                }
            }
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome) || event.getServer()!=level.getServer()) return;
        try {
            ticks++;
            step();
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL "+ex;
            ex.printStackTrace();
        }
        if (ticket) level.setChunkForced(X,Z,false);
        if (book!=null) book.close();
        System.out.println(PREFIX+outcome+" ticks="+ticks);
        anchor=null;
        level=null;
    }
}
