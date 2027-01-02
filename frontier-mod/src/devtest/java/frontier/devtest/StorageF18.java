package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.SettlementService;
import frontier.StorageController;
import frontier.StorageNetworks;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

/** Separate flat world, then a second process on its save. Only the placement stamps are fixtures. */
@EventBusSubscriber(modid="frontier_devtest")
public final class StorageF18 {
    private static final String PREFIX="FRONTIER F18 ", TANK="create:fluid_tank";
    private static final BlockPos MID=BASE.offset(20,6,9), LOW=MID.below(), HIGH=MID.above(),
            IRON=MID.east(4), PLATE=IRON.east();
    private static String outcome="IDLE",mode;
    private static ServerLevel level;
    private static ServerPlayer boss;
    private static NetworkBookF16 book;
    private static int ticks;
    private static UUID create,iron;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f18-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=action;
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+outcome+" ticks="+ticks),false);
            return outcome.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static void place(BlockPos pos,String id) {
        var state=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState();
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state) && level.getBlockEntity(pos)!=null,
                "place "+id+" at "+pos);
    }

    private static void toggle(boolean joined) throws Exception {
        var be=level.getBlockEntity(IRON);
        var method=be.getClass().getDeclaredMethod("toggleConnections");
        method.setAccessible(true);
        method.invoke(be);
        require(StorageController.connected(level,IRON,PLATE)==joined,"join="+joined);
    }

    private static StorageNetworks.Irrigation check(BlockPos port,boolean allowed,boolean conflict) {
        var decision=StorageNetworks.irrigation(SettlementService.context(boss,CORE,true),port);
        require((decision.id()!=null)==allowed && decision.conflict()==conflict && !decision.reason().isBlank(),
                "unexpected access "+port+" "+decision);
        return decision;
    }

    private static void same(UUID id,BlockPos... ports) {
        for (var p:ports) require(id.equals(check(p,true,false).id()),"new identity "+p);
    }

    private static IFluidHandler water(BlockPos port) {
        return level.getCapability(Capabilities.FluidHandler.BLOCK,port,Direction.NORTH);
    }

    private static void mixed() {
        for (var p:new BlockPos[]{IRON,PLATE}) {
            check(p,false,true);
            require(FluidStack.matches(water(p).drain(8192,SIMULATE),new FluidStack(Fluids.WATER,1000)),
                    "wrong combined stock "+p);
        }
    }

    private static void startStep() throws Exception {
        switch (ticks) {
            case 60 -> {
                book.post();
                place(MID,TANK);
                place(IRON,"better_fluids:iron_tank");
                place(PLATE,"better_fluids:iron_tank_plate");
            }
            case 80 -> {
                book.scan();
                book.connect(MID);
                check(MID,false,false);
                book.designate(MID,MID);
                create=check(MID,true,false).id();
                book.connect(IRON);
                book.designate(PLATE,IRON);
                iron=check(IRON,true,false).id();
                same(iron,PLATE);
                toggle(false);
                check(PLATE,false,false);
                same(iron,IRON);
                place(HIGH,TANK);
            }
            case 100 -> {
                same(create,HIGH,MID);
                place(LOW,TANK);
                book.connect(PLATE);
                check(PLATE,false,false);
                require(water(PLATE).fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"fill common");
                var stale=book.designation(PLATE,PLATE,true);
                toggle(true);
                book.page(stale,false);
                mixed();
                toggle(false);
                book.page(stale,false);
                check(PLATE,false,false);
                same(iron,IRON);
                toggle(true);
            }
            case 120 -> {
                book.scan();
                same(create,LOW,MID,HIGH);
                mixed();
                // Independent witness for the next process. No changes to the network ledger.
                var core=level.getBlockEntity(CORE);
                core.getPersistentData().putUUID("F18Create",create);
                core.getPersistentData().putUUID("F18Iron",iron);
                core.setChanged();
                outcome="PASS start create=1-2-3 iron=joined-cut-conflict stale=blocked water=1000";
            }
        }
    }

    private static void resumeStep() throws Exception {
        switch (ticks) {
            case 60 -> {
                boss.setPos(Vec3.atBottomCenterOf(FARM.south(2)));
                boss.containerMenu=new FactoriaCoreMenu(48,boss.getInventory(),CORE);
                var witness=level.getBlockEntity(CORE).getPersistentData();
                create=witness.getUUID("F18Create");
                iron=witness.getUUID("F18Iron");
                same(create,LOW,MID,HIGH);
                mixed();
                toggle(false);
                same(iron,IRON);
                check(PLATE,false,false);
                book.designate(PLATE,PLATE);
                toggle(true);
                mixed();
                toggle(false);
                book.clearDesignation(PLATE,PLATE);
                check(PLATE,false,false);
                book.clearDesignation(HIGH,MID);
                check(LOW,false,false);
                book.designate(LOW,MID);
                var fresh=check(HIGH,true,false).id();
                require(!create.equals(fresh),"reused designation");
                create=fresh;
                require(level.removeBlock(MID,false),"cannot split");
            }
            case 80 -> {
                check(LOW,false,false);
                check(HIGH,false,false);
                require(level.removeBlock(LOW,false) && level.removeBlock(HIGH,false),"remove branches");
                place(MID,TANK);
            }
            case 100 -> {
                check(MID,false,false);
                var q=new LandBook.Request(48,LandBook.Action.INSPECT,MID,MID,MID,LandBook.NONE,0,0);
                var card=book.page(q,true).getCompound("Device");
                var revoke=LandBook.deviceRequest(48,card,false);
                require(revoke!=null && revoke.action()==LandBook.Action.DISCONNECT_NETWORK
                        && LandBook.deviceRequest(48,card,true)==null,"replacement rights "+card);
                book.page(revoke,true);
                book.connect(MID);
                check(MID,false,false);
                book.designate(MID,MID);
                require(!create.equals(check(MID,true,false).id()),"replacement inherited order");
                var before=check(IRON,true,false).id();
                book.revoke(IRON,IRON);
                check(IRON,false,false);
                book.reconnect(IRON);
                check(IRON,false,false);
                book.designate(IRON,IRON);
                require(!before.equals(check(IRON,true,false).id()),"reconnected order");
                outcome="PASS resume persisted=both mixed=blocked split=isolated replacement=blocked reissued=new";
            }
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome) || event.getServer()!=level.getServer()) return;
        try {
            if (++ticks==1) {
                boss=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                book=new NetworkBookF16(level,MID);
                book.force();
            }
            if (mode.equals("start")) startStep(); else resumeStep();
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL "+mode+" "+ex;
            ex.printStackTrace();
        }
        if (book!=null) book.close();
        System.out.println(PREFIX+outcome+" ticks="+ticks);
        boss=null;
        book=null;
        level=null;
    }
}
