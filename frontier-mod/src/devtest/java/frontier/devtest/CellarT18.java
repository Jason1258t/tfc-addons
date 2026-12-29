package frontier.devtest;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.CellarF9Probe.require;
import static frontier.devtest.SupplyTest.item;

/** Disposable flat world. Only the TFC clock and the scheduling of two random ticks are accelerated.
 * Recipe, climate validity, stage transitions and all four outputs belong to the loaded mods. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CellarT18 {
    private static final String LOG="FRONTIER CELLAR18 ", WHEEL="firmalife:gouda_wheel";
    private static final String KNIFE="tfc:stone/knife/igneous_extrusive", SALT="tfc:salt_water";
    private static final BlockPos SITE=new BlockPos(1608,200,1608), DOOR=SITE.south(2), BARREL=SITE.south(5);
    private static final long AGED=29L*24000;
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static CellarT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final FakePlayer actor;
    private final CellarF9Probe probe;
    private final Object clock;
    private final Class<?> food;
    private CompoundTag original;
    private boolean forced,placed;
    private int ticks,step,settle;
    private long sealed;

    private CellarT18(ServerLevel level) throws Exception {
        this.level=level;
        actor=new FakePlayer(level,new GameProfile(new UUID(18,696000),"CellarTest"));
        probe=new CellarF9Probe(level);
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-cellar18-test").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!result.equals("IDLE")) return 0;
            try {
                run=new CellarT18(c.getSource().getServer().overworld());
                result="RUNNING accelerated=true";
            } catch (Exception | LinkageError failure) { fail(failure); }
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return run!=null?1:0;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return result.startsWith("PASS ")?1:0;
        })));
    }

    @SubscribeEvent public static void placement(BlockEvent.EntityPlaceEvent event) {
        if (run!=null && event.getLevel()==run.level && SITE.equals(event.getPos()) && event.getEntity()==run.actor)
            run.placed=true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (run==null || run.level.getServer()!=event.getServer()) return;
        try {
            if (++run.ticks==1) run.forced=run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,true);
            if (run.ticks<30) return;
            require(run.ticks<360,"timeout step="+run.step+" block="+run.level.getBlockState(SITE));
            run.advance();
        } catch (Exception | LinkageError | AssertionError failure) { fail(failure); }
    }

    private static void fail(Throwable failure) {
        if (run!=null) try {run.close();} catch (Exception e) {failure.addSuppressed(e);}
        failure.printStackTrace();
        result="FAIL ASSERTFAIL step="+(run==null?-1:run.step)+" "+failure;
        System.out.println(LOG+result);
        run=null;
    }

    private void close() throws Exception {
        try {
            if (original!=null) {
                clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,original.getFloat("calendarTickRate"));
                clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,original.getBoolean("arePlayersLoggedOn"));
            }
        } finally {
            if (forced) level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,false);
        }
    }

    private static Object read(Object object,String name) throws Exception {
        return object.getClass().getMethod(name).invoke(object);
    }

    private static BlockState block(String name) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(name)).orElseThrow().defaultBlockState();
    }

    private void build(BlockPos p,BlockState state) {
        require(level.isEmptyBlock(p) && level.setBlock(p,state,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE),"occupied "+p);
    }

    private void room() throws Exception {
        var wall=block("firmalife:sealed_bricks");
        var door=block("firmalife:sealed_brick_door").setValue(DoorBlock.FACING,Direction.SOUTH).setValue(DoorBlock.OPEN,true);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) for (int y=-1;y<=3;y++) {
            var p=SITE.offset(x,y,z);
            require(level.isEmptyBlock(p),"blocked room "+p);
            if (Math.abs(x)==2 || Math.abs(z)==2 || y==-1 || y==3)
                build(p,p.equals(DOOR)?door.setValue(DoorBlock.HALF,DoubleBlockHalf.LOWER)
                        :p.equals(DOOR.above())?door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER):wall);
        }
        for (int z=3;z<=5;z++) for (int x=0;x<=1;x++) build(SITE.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        build(BARREL.east(),Blocks.CHEST.defaultBlockState());
        require(probe.detected(SITE),"open door not recognised as a cellar boundary");
        actor.setPos(Vec3.atBottomCenterOf(DOOR.south()));
    }

    private void passDoor(int direction) {
        require(level.getBlockState(DOOR).getValue(DoorBlock.OPEN)
                && level.getBlockState(DOOR.above()).getValue(DoorBlock.OPEN),"door closed");
        for (int i=0;i<8;i++) actor.move(MoverType.SELF,new Vec3(0,0,direction*.25));
        require(actor.blockPosition().equals(DOOR.offset(0,0,direction)) && level.noCollision(actor),
                "blocked doorway "+actor.position());
    }

    private void use(BlockPos pos,Vec3 point) {
        var hit=level.clip(new ClipContext(actor.getEyePosition(),point,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,actor));
        require(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)
                && actor.gameMode.useItemOn(actor,level,actor.getMainHandItem(),HAND,hit).consumesAction(),
                "interaction "+pos+" hit="+hit+" hand="+actor.getMainHandItem());
    }

    private void skip(long delta) throws Exception {
        long before=probe.now();
        require(delta>0,"invalid skip "+delta);
        clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,delta);
        require(probe.now()==before+delta,"unexpected TFC clock rate");
        System.out.println(LOG+"accelerated skipForwardBy="+delta+" playerTicks="+probe.now());
    }

    private IFluidHandler tank() throws Exception {
        return (IFluidHandler)read(level.getBlockEntity(BARREL),"getInventory");
    }

    private void toggle() throws Exception {
        var state=level.getBlockState(BARREL);
        state.getBlock().getClass().getMethod("toggleSeal",Level.class,BlockPos.class,BlockState.class)
                .invoke(null,level,BARREL,state);
    }

    private void begin() throws Exception {
        room();
        original=(CompoundTag)read(clock,"write");
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
        var manager=level.getRecipeManager();
        var recipe=manager.byKey(ResourceLocation.parse("firmalife:barrel_sealed/gouda_wheel")).orElseThrow().value();
        require((int)read(recipe,"getDuration")==16000
                && manager.byKey(ResourceLocation.parse("tfc:crafting/stone/knife/igneous_extrusive")).isPresent(),
                "wheel or knife recipe changed");
        build(BARREL,block("tfc:wood/barrel/oak"));
        var fluid=new FluidStack(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(SALT)).orElseThrow(),1000);
        var input=item("firmalife:food/milk_curd").copyWithCount(3);
        require(!(boolean)food.getMethod("isRotten",ItemStack.class).invoke(null,input)
                && tank().fill(fluid,IFluidHandler.FluidAction.EXECUTE)==1000
                && ((IItemHandler)tank()).insertItem(2,input,false).isEmpty()
                && read(level.getBlockEntity(BARREL),"getRecipe")==recipe,"live recipe mismatch");
        toggle();
        sealed=(long)read(level.getBlockEntity(BARREL),"getSealedTick");
        require(sealed==probe.now(),"seal");
        skip(15980);
        step=1;
    }

    private void place() throws Exception {
        var inventory=(IItemHandler)tank();
        var wheel=block(WHEEL).getBlock();
        long elapsed=probe.now()-sealed;
        if (!inventory.getStackInSlot(2).is(wheel.asItem())) {
            require(elapsed<=16001,"missing wheel "+level.getBlockEntity(BARREL).saveWithoutMetadata(level.registryAccess()));
            return;
        }
        require(elapsed>16000,"early wheel");
        toggle();
        var held=inventory.extractItem(2,1,false);
        require(held.is(wheel.asItem()) && held.getCount()==1 && inventory.getStackInSlot(2).isEmpty(),"wheel extraction");
        var salt=tank().getFluidInTank(0);
        require(salt.getAmount()==250 && BuiltInRegistries.FLUID.getKey(salt.getFluid()).toString().equals(SALT),"salt "+salt);
        passDoor(-1);
        actor.setItemInHand(HAND,held);
        use(SITE.below(),Vec3.atCenterOf(SITE.below()));
        require(placed && actor.getInventory().isEmpty(),"placement or input not consumed");
        wheel("fresh",4);
        System.out.println(LOG+"recipe elapsed="+elapsed+" placed="+level.getBlockState(SITE));
        step=2;
    }

    private boolean wheel(String age,int count) {
        var state=level.getBlockState(SITE);
        var props=state.getBlock().getStateDefinition();
        require(state.is(block(WHEEL).getBlock()) && age.equalsIgnoreCase(state.getValue(props.getProperty("age")).toString())
                && Integer.valueOf(count).equals(state.getValue(props.getProperty("count")))
                && Boolean.FALSE.equals(state.getValue(props.getProperty("rack"))),
                "wheel "+state);
        return Boolean.TRUE.equals(state.getValue(props.getProperty("aging")));
    }

    private long counter() throws Exception {
        return (long)read(level.getBlockEntity(SITE),"getTicksSinceUpdate");
    }

    private void climate() throws Exception {
        var room=probe.query(SITE);
        require(room!=null && room==probe.query(SITE.south()) && !(boolean)read(room,"isGreenhouse"),"cellar not tracked");
        float temp=(float)room.getClass().getMethod("getEffectiveTemperature",Level.class).invoke(room,level);
        require(temp<=16 && wheel("fresh",4),"cellar climate "+temp);
        System.out.println(LOG+"door=open climate="+temp+" elapsed="+counter());
    }

    private void mature() throws Exception {
        climate();
        skip(AGED-1-counter());
        var state=level.getBlockState(SITE);
        require(counter()==AGED-1 && state.isRandomlyTicking(),"clock before threshold");
        state.randomTick(level,SITE,level.random);
        require(wheel("fresh",4) && counter()==AGED-1,"aged early or timer reset");
        skip(1);
        require(counter()==AGED,"clock at threshold");
        level.getBlockState(SITE).randomTick(level,SITE,level.random);
        require(wheel("aged",4) && counter()==0,"no upgrade");
        System.out.println(LOG+"accelerated randomTick=695999,696000 state="+level.getBlockState(SITE));
    }

    private void slice() throws Exception {
        var knife=item(KNIFE);
        actor.setItemInHand(HAND,knife);
        long date=(long)food.getMethod("getRoundedCreationDate").invoke(null);
        var output=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("firmalife:food/gouda")).orElseThrow();
        for (int n=1;n<=4;n++) {
            use(SITE,Vec3.atLowerCornerOf(SITE).add(.6875,.4,.6875));
            require(actor.getInventory().countItem(output)==n && actor.getMainHandItem().getCount()==1
                    && actor.getMainHandItem().is(knife.getItem())
                    && actor.getMainHandItem().getDamageValue()==0,"cut "+n);
            if (n<4) require(wheel("aged",4-n) && !level.getBlockState(SITE).isRandomlyTicking(),"remaining slices "+n);
        }
        require(level.isEmptyBlock(SITE) && level.getBlockEntity(SITE)==null,"wheel not gone");
        passDoor(1);
        var chest=(ChestBlockEntity)level.getBlockEntity(BARREL.east());
        var inventory=actor.getInventory();
        int slot=0;
        for (int i=0;i<inventory.getContainerSize();i++) {
            var stack=inventory.getItem(i);
            if (!stack.is(output)) continue;
            var data=((CompoundTag)stack.save(level.registryAccess())).getCompound("components").getCompound("tfc:food");
            var traits=data.getList("traits",Tag.TAG_STRING);
            require(traits.size()==1 && traits.getString(0).equals("firmalife:aged")
                    && data.getLong("creation_date")==date && !(boolean)food.getMethod("isRotten",ItemStack.class).invoke(null,stack),
                    "wrong portion "+data);
            System.out.println(LOG+"slices="+stack.getCount()+" "+data);
            chest.setItem(slot++,inventory.removeItemNoUpdate(i));
        }
        require(chest.countItem(output)==4 && inventory.countItem(output)==0,"output transfer");
    }

    private void advance() throws Exception {
        switch (step) {
            case 0 -> begin();
            case 1 -> place();
            case 2 -> {
                if (!wheel("fresh",4)) return;
                climate();
                skip(AGED-256-counter());
                settle=ticks+120; // let Hardcore refresh its room at the new date before testing the boundary
                step=3;
            }
            case 3 -> {
                if (ticks<settle) return;
                mature();
                slice();
                close();
                result="PASS door=open aged=696000 slices=4 knifeDamage=0 wheel=gone salt=250 accelerated=true";
                System.out.println(LOG+result);
                run=null;
            }
            default -> throw new AssertionError(step);
        }
    }
}
