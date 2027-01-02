package frontier.devtest;

import frontier.IrrigationIntake;
import frontier.StorageController;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** Stand only. The barrel marks a test node and carries its saved buffer, never a water source. */
@EventBusSubscriber(modid="frontier_devtest")
public final class IrrigationIntakeF17 {
    private static final String PREFIX="FRONTIER F17 ", KEY="FrontierF17Buffer", RIVER="tfc:river_water";
    private static final BlockPos SITE=new BlockPos(1702,225,1702);
    private static final Lane CREATE=new Lane("create",SITE,SITE.above(),Direction.EAST);
    private static final Lane IRON=new Lane("better",SITE.east(4),SITE.east(5),Direction.DOWN);
    private static final int X=SITE.getX()>>4,Z=SITE.getZ()>>4;
    private static ServerLevel level;
    private static String outcome="IDLE",mode;
    private static boolean ticket;
    private static int ticks;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f17-test").requires(src->src.hasPermission(4));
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

    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static void place(BlockPos pos,String id) {
        var state=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState();
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state) && level.getBlockEntity(pos)!=null,
                "place "+id+" at "+pos);
    }

    private static FluidStack fluid(String id,int amount) {
        return new FluidStack(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(id)).orElseThrow(),amount);
    }

    private static FluidStack water(int amount) { return new FluidStack(Fluids.WATER,amount); }

    private record Lane(String name,BlockPos feed,BlockPos outlet,Direction toward) {
        BlockPos node() { return outlet.relative(toward.getOpposite()); }

        IFluidHandler tank() {
            var handler=level.getCapability(Capabilities.FluidHandler.BLOCK,feed,Direction.NORTH);
            if (handler==null) throw new AssertionError("no inlet "+name);
            return handler;
        }

        void source(FluidStack expected) {
            var measured=tank().drain(8192,SIMULATE);
            require(FluidStack.matches(measured,expected),name+" expected "+expected+" got "+measured);
        }

        void supply(FluidStack stack) {
            source(FluidStack.EMPTY);
            require(tank().fill(stack.copy(),EXECUTE)==stack.getAmount(),name+" could not fill "+stack);
            source(stack);
        }

        void refusal(IrrigationIntake intake,FluidStack stack) {
            var old=intake.save(level.registryAccess());
            require(intake.simulate(level,node(),toward,1000)==0 && intake.receive(level,node(),toward,1000)==0
                    && old.equals(intake.save(level.registryAccess())),name+" unexpected acceptance "+stack);
            source(stack);
        }

        IrrigationIntake reload(IrrigationIntake intake) {
            var saved=intake.save(level.registryAccess());
            var next=new IrrigationIntake(1000);
            next.load(level.registryAccess(),saved);
            require(next.amount()==intake.amount() && next.fluid().equals(intake.fluid())
                    && saved.equals(next.save(level.registryAccess())),name+" changed in NBT round trip");
            return next;
        }

        void run() {
            var buf=new IrrigationIntake(1000);
            supply(water(1357));
            require(buf.simulate(level,node(),toward,813)==813 && buf.amount()==0
                    && buf.receive(level,node(),toward.getOpposite(),437)==0
                    && buf.receive(level,node(),toward,0)==0 && buf.receive(level,node(),toward,-1)==0,
                    name+" simulation or direction");
            source(water(1357));
            require(buf.receive(level,node(),toward,437)==437 && buf.amount()==437
                    && buf.fluid().equals("minecraft:water"),name+" first intake");
            source(water(920));
            buf=reload(buf);
            require(!buf.spend(438) && !buf.spend(0) && !buf.spend(-1)
                    && buf.receive(level,node(),toward,Integer.MAX_VALUE)==563
                    && buf.amount()==1000 && buf.receive(level,node(),toward,1)==0,name+" overflow");
            source(water(357));
            require(buf.spend(613) && buf.amount()==387 && buf.simulate(level,node(),toward,613)==357,
                    name+" partial preview");
            source(water(357));
            require(buf.receive(level,node(),toward,613)==357 && buf.amount()==744
                    && buf.receive(level,node(),toward,613)==0 && !buf.spend(745),name+" partial drain");
            var river=fluid(RIVER,223);
            supply(river);
            refusal(buf,river);
            require(buf.spend(744) && buf.fluid().isEmpty() && buf.receive(level,node(),toward,999)==223
                    && RIVER.equals(buf.fluid()),name+" river intake");
            buf=reload(buf);
            var tooSmall=new IrrigationIntake(222);
            tooSmall.load(level.registryAccess(),buf.save(level.registryAccess()));
            require(tooSmall.amount()==0 && buf.spend(223),name+" capacity or river dose");
            var marked=water(117);
            marked.set(DataComponents.CUSTOM_NAME,Component.literal("F17"));
            for (var rejected:new FluidStack[]{fluid("tfc:salt_water",117),marked}) {
                supply(rejected);
                refusal(buf,rejected);
                require(FluidStack.matches(tank().drain(rejected.copy(),EXECUTE),rejected),name+" fixture drain");
            }
            supply(water(188));
            require(buf.simulate(level,node(),toward,180)==180
                    && FluidStack.matches(tank().drain(water(143),EXECUTE),water(143))
                    && buf.receive(level,node(),toward,180)==45 && buf.amount()==45,name+" stale preview");
            source(FluidStack.EMPTY);
            supply(water(301));
            require(buf.receive(level,node(),toward,101)==101 && buf.amount()==146,name+" final dose");
            source(water(200));
            var marker=level.getBlockEntity(node());
            marker.getPersistentData().put(KEY,buf.save(level.registryAccess()));
            marker.setChanged();
            System.out.println(PREFIX+name+" side="+toward.getOpposite()+" spent=1357+223 partial=357 stale=45 salt=0 marked=0 buffer=146 source=200");
        }

        void resume() {
            var marker=level.getBlockEntity(node());
            require(marker!=null && marker.getBlockState().is(Blocks.BARREL),name+" missing fixture");
            var buf=new IrrigationIntake(1000);
            buf.load(level.registryAccess(),marker.getPersistentData().getCompound(KEY));
            source(water(200));
            require(buf.amount()==146 && buf.fluid().equals("minecraft:water") && !buf.spend(147)
                    && buf.receive(level,node(),toward,900)==200 && buf.spend(346)
                    && !buf.spend(1) && buf.fluid().isEmpty(),name+" reload");
            source(FluidStack.EMPTY);
            marker.getPersistentData().remove(KEY);
            marker.setChanged();
        }
    }

    private static void step() {
        if (ticks==1) ticket=level.setChunkForced(X,Z,true);
        if (ticks==60 && mode.equals("start")) {
            for (var p:BlockPos.betweenClosed(SITE.offset(-2,-1,-1),SITE.offset(6,2,1)))
                require(level.isEmptyBlock(p) && level.getBlockEntity(p)==null,"occupied fixture "+p);
            place(CREATE.feed(),"create:fluid_tank");
            place(CREATE.outlet(),"create:fluid_tank");
            place(IRON.feed(),"better_fluids:iron_tank");
            place(IRON.outlet(),"better_fluids:iron_tank_plate");
            for (var lane:new Lane[]{CREATE,IRON}) place(lane.node(),"minecraft:barrel");
        }
        if (ticks!=90) return;
        require(StorageController.at(level,CREATE.outlet()).orElseThrow().pos().equals(CREATE.feed())
                && StorageController.connected(level,IRON.feed(),IRON.outlet()),"two live assemblies required");
        for (var lane:new Lane[]{CREATE,IRON}) {
            if (mode.equals("start")) lane.run();
            else lane.resume();
        }
        outcome=mode.equals("start") ? "PASS start create=146+200 better=146+200" : "PASS resume create=0 better=0";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome) || event.getServer()!=level.getServer()) return;
        try {
            ticks++;
            step();
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL "+mode+" "+ex;
            ex.printStackTrace();
        }
        if (ticket) level.setChunkForced(X,Z,false);
        System.out.println(PREFIX+outcome+" ticks="+ticks);
        level=null;
    }
}
