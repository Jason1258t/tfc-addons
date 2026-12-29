package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.SettlementService;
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
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.SupplyTest.BASE;
import static frontier.devtest.SupplyTest.CORE;
import static frontier.devtest.SupplyTest.OWNER;
import static frontier.devtest.SupplyTest.require;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

/** Separate world. Only the pump transfers water. No calls to its internal pressure or fluid methods. */
@EventBusSubscriber(modid="frontier_devtest")
public final class F18Pump {
    private static final String PREFIX="FRONTIER F18P ", CREATE="create:fluid_tank";
    private static final int VOLUME=512;
    private static final BlockPos SITE=BASE.offset(20,6,9);
    private static final Lane create=new Lane(SITE,CREATE), iron=new Lane(SITE.south(4),"better_fluids:iron_tank");
    private static ServerLevel level;
    private static ServerPlayer boss;
    private static NetworkBookF16 book;
    private static int ticks;
    private static String outcome="IDLE";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f18-pump").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!"IDLE".equals(outcome)) return 0;
            level=c.getSource().getServer().overworld();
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

    private static BlockState state(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState();
    }

    private static void place(BlockPos pos,BlockState state) {
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state) && level.getBlockEntity(pos)!=null,
                "place "+state+" at "+pos);
    }

    private static IFluidHandler tank(BlockPos pos) {
        var handler=level.getCapability(Capabilities.FluidHandler.BLOCK,pos,Direction.NORTH);
        if (handler==null) throw new AssertionError("no inlet "+pos);
        return handler;
    }

    private static int amount(BlockPos pos) {
        var fluid=tank(pos).drain(8192,SIMULATE);
        require(fluid.isEmpty() || FluidStack.matches(fluid,new FluidStack(Fluids.WATER,fluid.getAmount())),
                "unexpected fluid "+fluid+" at "+pos);
        return fluid.getAmount();
    }

    private static final class Lane {
        final BlockPos source,pump,cog,target;
        final String type;
        UUID designation;
        BlockState pipe;
        int previous,first,complete;

        Lane(BlockPos source,String type) {
            this.source=source;
            this.type=type;
            pump=source.east(2);
            target=source.east(4);
            cog=pump.above();
        }

        void tanks() {
            place(source,state(type));
            place(target,state(CREATE));
        }

        UUID current() {
            return StorageNetworks.irrigation(SettlementService.context(boss,CORE,true),source).id();
        }

        void assemble() throws Exception {
            book.connect(source);
            book.designate(source,source);
            designation=current();
            require(designation!=null && amount(source)==0 && amount(target)==0,"dirty lane "+type);
            require(tank(source).fill(new FluidStack(Fluids.WATER,VOLUME),EXECUTE)==VOLUME,"fill "+type);
            place(pump,state("create:mechanical_pump").setValue(BlockStateProperties.FACING,Direction.EAST));
            // Direct placement bypasses Create's getStateForPlacement. Match getAxisState(X)
            // on all six faces, including the side later updated by the motor above the inlet.
            pipe=state("create:fluid_pipe");
            for (var d:Direction.values())
                pipe=pipe.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(d),d.getAxis()==Direction.Axis.X);
            place(pump.west(),pipe);
            place(pump.east(),pipe);
            place(cog,state("create:cogwheel").setValue(BlockStateProperties.AXIS,Direction.Axis.X));
            checkPipes();
        }

        void checkPipes() {
            var inlet=level.getBlockState(pump.west());
            var outlet=level.getBlockState(pump.east());
            if (inlet!=pipe || outlet!=pipe)
                throw new AssertionError("unexpected branches "+type+" inlet="+inlet+" outlet="+outlet);
        }

        float rpm() throws Exception {
            var be=level.getBlockEntity(pump);
            return (float)be.getClass().getMethod("getSpeed").invoke(be);
        }

        void power() throws Exception {
            checkPipes();
            require(rpm()==0 && amount(source)==VOLUME && amount(target)==0 && designation.equals(current()),
                    "transfer without drive "+type);
            place(cog.west(),state("create:creative_motor").setValue(BlockStateProperties.FACING,Direction.EAST));
            checkPipes();
            System.out.println(PREFIX+type+" tick="+ticks+" stopped=verified source="+VOLUME+" target=0 pipes="+pipe);
        }

        void observe() throws Exception {
            checkPipes();
            int remaining=amount(source),received=amount(target);
            boolean balanced=remaining+received==VOLUME && received>=previous;
            if (!balanced || ticks%100==0 || received>0 && first==0 || received==VOLUME && complete==0)
                System.out.println(PREFIX+type+" tick="+ticks+" rpm="+rpm()+" source="+remaining+" target="+received
                        +" pump="+level.getBlockState(pump)+" pipes="+level.getBlockState(pump.west())+" "+level.getBlockState(pump.east()));
            require(balanced,"water balance "+type+" "+remaining+"+"+received+" previous="+previous);
            previous=received;
            if (first==0 && received>0) {
                require(remaining>0 && Math.abs(rpm())>0 && designation.equals(current()),"first flow "+type);
                first=received;
                book.clearDesignation(source,source);
                require(current()==null && amount(source)==remaining && amount(target)==received,"clear spent water "+type);
            }
            if (received==VOLUME && complete==0) {
                require(received>first && first>0 && current()==null,"external pump stopped "+type);
                book.live(source,source);
                complete=ticks;
            }
        }
    }

    private static void step() throws Exception {
        if (ticks==1) {
            boss=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            book=new NetworkBookF16(level,SITE);
            book.force();
        }
        if (ticks==60) {
            book.post();
            create.tanks();
            iron.tanks();
        }
        if (ticks==80) {
            book.scan();
            create.assemble();
            iron.assemble();
        }
        if (ticks==110) {
            create.power();
            iron.power();
        }
        if (ticks<=110) return;
        create.observe();
        iron.observe();
        if (create.complete>0 && iron.complete>0 && ticks>=Math.max(create.complete,iron.complete)+20)
            outcome="PASS create="+create.previous+" better="+iron.previous+" first="+create.first+"/"+iron.first
                    +" stalled=0 external=continued";
        require(ticks<680,"timeout create="+create.previous+" better="+iron.previous);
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
        if (book!=null) book.close();
        System.out.println(PREFIX+outcome+" ticks="+ticks);
        boss=null;
        book=null;
        level=null;
    }
}
