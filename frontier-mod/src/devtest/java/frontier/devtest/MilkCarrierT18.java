package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Frontier;
import frontier.MilkVat;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** One actual item from an oak barrel recipe. No synthetic barrel components or direct vat writes. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MilkCarrierT18 {
    private static final String LOG="FRONTIER CARRIER18 ", OAK="tfc:wood/barrel/oak";
    private static final UUID OWNER=new UUID(18,900010);
    private static final BlockPos SITE=new BlockPos(1602,190,1603), TO=SITE.east(8), DROP=SITE.east(5),
            TEST=DROP.south(2), WORK=SITE.south(7);
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static MilkCarrierT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final boolean resume;
    private final Class<?> carrier,destination;
    private ServerPlayer player;
    private ChestBlockEntity receipt;
    private boolean forced;
    private int ticks;

    private MilkCarrierT18(ServerLevel level,boolean resume) throws Exception {
        this.level=level;
        this.resume=resume;
        carrier=Class.forName("frontier.MilkCarrier");
        destination=Class.forName("frontier.DairyDestination");
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-carrier18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (run!=null || !result.equals("IDLE")) return 0;
            try {
                run=new MilkCarrierT18(c.getSource().getServer().overworld(),action.equals("resume"));
                result="RUNNING "+action;
            } catch (Exception failure) {result="ASSERTFAIL "+failure;}
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return run==null?0:1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return result.startsWith("PASS")?1:0;
        })));
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (run==null || run.level.getServer()!=e.getServer()) return;
        try {
            if (++run.ticks==1) run.forced=run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,true);
            if (run.ticks<40) return;
            run.player=FakePlayerFactory.get(run.level,new GameProfile(OWNER,"VatCarrier"));
            if (run.resume) run.unload();
            else run.pack();
            result=run.resume ? "PASS restored=10000 store=10000 work=2,4,6,8,10 reserve=0 empty=true"
                    : "PASS packed=10000 reserve=30000 weight=ONE";
        } catch (Exception | LinkageError | AssertionError error) {
            error.printStackTrace();
            result="ASSERTFAIL "+error;
        }
        if (run.forced) run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,false);
        System.out.println(LOG+result);
        run=null;
    }

    private static void check(boolean ok,String message) {if (!ok) throw new AssertionError(message);}
    private static ResourceLocation id(String key) {return ResourceLocation.parse(key);}
    private static ItemStack item(String name) {return new ItemStack(BuiltInRegistries.ITEM.getOptional(id(name)).orElseThrow());}
    private static FluidStack milk(int amount) {
        return new FluidStack(BuiltInRegistries.FLUID.getOptional(id("minecraft:milk")).orElseThrow(),amount);
    }
    private Method method(String name,Class<?>... types) throws Exception {
        var m=carrier.getDeclaredMethod(name,types);
        m.setAccessible(true);
        return m;
    }
    private boolean empty(ItemStack stack) throws Exception {
        return (boolean)method("empty",ItemStack.class).invoke(null,stack);
    }
    private int amount(ItemStack stack) throws Exception {
        return (int)method("amount",ItemStack.class).invoke(null,stack);
    }
    private ItemStack hand() {return player.getMainHandItem();}
    private MilkVat vat(BlockPos pos) {return (MilkVat)level.getBlockEntity(pos);}
    private Object source(BlockPos pos) throws Exception {
        var constructor=destination.getDeclaredConstructor(UUID.class,BlockPos.class,int.class);
        constructor.setAccessible(true);
        return constructor.newInstance(vat(pos).identity(),pos,vat(pos).capacity());
    }
    private boolean pickup(String name,UUID owner,Object from,int amount,ItemStack stack) throws Exception {
        return (boolean)method(name,ServerLevel.class,BlockPos.class,UUID.class,destination,int.class,ItemStack.class)
                .invoke(null,level,SITE,owner,from,amount,stack);
    }
    private boolean store() throws Exception {
        return (boolean)method("store",ServerLevel.class,BlockPos.class,UUID.class,destination,ItemStack.class)
                .invoke(null,level,TO,OWNER,source(TO),hand());
    }
    private boolean room() throws Exception {
        return (boolean)method("room",ServerLevel.class,BlockPos.class,UUID.class,destination)
                .invoke(null,level,TO,OWNER,source(TO));
    }
    private boolean pour(BlockPos pos,int requested) throws Exception {
        return (boolean)method("pour",ServerLevel.class,BlockPos.class,int.class,ItemStack.class)
                .invoke(null,level,pos,requested,hand());
    }

    private void build(BlockPos pos,int width) {
        for (int x=0;x<width;x++) for (int z=0;z<width;z++) for (int y=0;y<=width;y++) {
            var p=pos.offset(x,y,z);
            check(level.isEmptyBlock(p),"blocked "+p);
            if (y==0) level.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
            var block=p.equals(pos)?Frontier.MILK_VAT.get():Frontier.MILK_VAT_SECTION.get();
            level.setBlockAndUpdate(p,block.defaultBlockState());
            block.setPlacedBy(level,p,level.getBlockState(p),player,new ItemStack(block));
        }
    }

    private void fill() {
        var bucket=item("tfc:wooden_bucket");
        player.setPos(Vec3.atBottomCenterOf(SITE.north(2)));
        var hit=new BlockHitResult(Vec3.atCenterOf(SITE),Direction.NORTH,SITE,false);
        player.setItemInHand(HAND,bucket);
        for (int i=0;i<40;i++) {
            check(hand().getCapability(Capabilities.FluidHandler.ITEM).fill(milk(1000),EXECUTE)==1000,"bucket "+i);
            check(player.gameMode.useItemOn(player,level,hand(),HAND,hit).consumesAction()
                    && hand().getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0).isEmpty(),"click "+i);
        }
        receipt.setItem(0,hand());
        player.setItemInHand(HAND,ItemStack.EMPTY);
    }

    private ItemStack craft() {
        var inputs=new ArrayList<ItemStack>();
        for (int i=0;i<9;i++) inputs.add(i==1 || i==4?ItemStack.EMPTY:item("tfc:wood/lumber/oak"));
        var grid=CraftingInput.of(3,3,inputs);
        var hit=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        check(hit.id().toString().equals("tfc:crafting/wood/barrel/oak"),"recipe "+hit.id());
        return hit.value().assemble(grid,level.registryAccess());
    }

    private String weight() throws Exception {
        return Class.forName("net.dries007.tfc.util.Helpers").getMethod("getCarryCount",Container.class)
                .invoke(null,player.getInventory()).toString();
    }

    private void take(int mb) throws Exception {
        var from=source(SITE);
        var before=hand().save(level.registryAccess());
        var available=vat(SITE).tank().getFluidInTank(0);
        check(pickup("ready",OWNER,from,mb,hand()) && before.equals(hand().save(level.registryAccess()))
                && FluidStack.matches(available,vat(SITE).tank().getFluidInTank(0)),"preview "+mb);
        check(pickup("take",OWNER,from,mb,hand()) && amount(hand())==mb
                && !pickup("take",OWNER,from,mb,hand()) && hand().getMaxStackSize()==1
                && weight().equals("ONE"),"filled "+mb+" "+hand().save(level.registryAccess()));
        var actual=hand().getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0);
        check(FluidStack.matches(actual,milk(mb)) && available.getAmount()==vat(SITE).tank()
                .getFluidInTank(0).getAmount()+mb,"volume "+mb);
    }

    private void pack() throws Exception {
        build(SITE,2);
        build(TO,1);
        level.setBlockAndUpdate(DROP.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(DROP,Blocks.CHEST.defaultBlockState());
        receipt=(ChestBlockEntity)level.getBlockEntity(DROP);
        fill();
        var cargo=craft();
        player.setItemInHand(HAND,cargo);
        check(cargo.is(item(OAK).getItem()) && empty(hand()) && weight().equals("NONE"),"craft "+cargo.save(level.registryAccess()));
        var from=source(SITE);
        var named=cargo.copy();
        named.set(DataComponents.CUSTOM_NAME,Component.literal("private"));
        check(!pickup("take",OWNER,from,2000,named) && !pickup("take",OWNER,from,2000,cargo.copyWithCount(2))
                && !pickup("take",new UUID(9,8),from,2000,cargo) && !pickup("take",OWNER,source(TO),2000,cargo)
                && !pickup("take",OWNER,from,3000,cargo) && !pickup("take",OWNER,from,12000,cargo)
                && vat(SITE).tank().getFluidInTank(0).getAmount()==40000 && empty(cargo),"guard before extraction");
        take(10000);
        var entity=new ItemEntity(level,DROP.getX()+.5,DROP.getY()+1.2,DROP.getZ()+.5,hand());
        player.setItemInHand(HAND,ItemStack.EMPTY);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.setNoGravity(true);
        entity.setUnlimitedLifetime();
        entity.setNeverPickUp();
        check(level.addFreshEntity(entity),"dropped carrier");
        receipt.getPersistentData().putUUID("Carrier",entity.getUUID());
        receipt.getPersistentData().putUUID("Source",vat(SITE).identity());
        receipt.getPersistentData().putLong("Seal",seal(entity.getItem()));
        receipt.setChanged();
    }

    private long seal(ItemStack stack) {
        var image=(net.minecraft.nbt.CompoundTag)stack.save(level.registryAccess());
        var value=image.getCompound("components").getCompound("tfc:barrel");
        check(value.contains("sealedTick",4) && !value.contains("recipeTick"),"seal or recipe "+value);
        return value.getLong("sealedTick");
    }

    private void pickup(ItemEntity entity) throws Exception {
        player.setPos(entity.position());
        entity.setNoPickUpDelay();
        entity.playerTouch(player);
        check(entity.isRemoved() && amount(hand())==10000 && seal(hand())==receipt.getPersistentData().getLong("Seal")
                && weight().equals("ONE"),"pickup "+hand());
    }

    private IFluidHandler tank(BlockPos pos) throws Exception {
        var be=level.getBlockEntity(pos);
        return (IFluidHandler)be.getClass().getMethod("getInventory").invoke(be);
    }

    private void placeAndRecover() throws Exception {
        level.setBlockAndUpdate(TEST.below(),Blocks.STONE.defaultBlockState());
        player.setPos(Vec3.atBottomCenterOf(TEST.north(2)));
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(TEST),Direction.UP,TEST.below(),false);
        check(player.gameMode.useItemOn(player,level,hand(),HAND,hit).consumesAction() && hand().isEmpty()
                && FluidStack.matches(tank(TEST).getFluidInTank(0),milk(10000))
                && level.getBlockState(TEST).getValues().entrySet().stream()
                .anyMatch(e->e.getKey().getName().equals("sealed") && Boolean.TRUE.equals(e.getValue())),"placed sealed barrel");
        player.setItemInHand(HAND,item("tfc:metal/axe/wrought_iron"));
        check(player.gameMode.destroyBlock(TEST) && level.isEmptyBlock(TEST),"break sealed barrel");
        receipt.setItem(1,hand());
        player.setItemInHand(HAND,ItemStack.EMPTY);
        var drops=level.getEntitiesOfClass(ItemEntity.class,new AABB(TEST).inflate(.5));
        check(drops.size()==1,"sealed loot "+drops);
        pickup(drops.getFirst());
    }

    private void unload() throws Exception {
        receipt=(ChestBlockEntity)level.getBlockEntity(DROP);
        var record=receipt.getPersistentData();
        check(record.getUUID("Source").equals(vat(SITE).identity()) && vat(SITE).tank().getFluidInTank(0).getAmount()==30000,
                "reserve on restart");
        pickup((ItemEntity)level.getEntity(record.getUUID("Carrier")));
        placeAndRecover();
        check(room() && store() && !store() && !room() && empty(hand())
                && FluidStack.matches(vat(TO).tank().getFluidInTank(0),milk(10000)),"full-store transfer");
        for (int i=1;i<=5;i++) {
            var p=WORK.east(2*i);
            int mb=2000*i;
            level.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(p,BuiltInRegistries.BLOCK.getOptional(id(OAK)).orElseThrow().defaultBlockState());
            take(mb);
            var held=hand().save(level.registryAccess());
            check(!store() && !pour(p,i==1?4000:2000) && (i==1 || !pour(WORK.east(2),mb))
                    && held.equals(hand().save(level.registryAccess())) && tank(p).getFluidInTank(0).isEmpty(),"reject "+mb);
            check(pour(p,mb) && !pour(p,mb) && empty(hand()) && FluidStack.matches(tank(p).getFluidInTank(0),milk(mb)),
                    "working barrel "+mb);
        }
        check(!pickup("take",OWNER,source(SITE),2000,hand()) && vat(SITE).tank().getFluidInTank(0).isEmpty()
                && empty(hand()) && FluidStack.matches(vat(TO).tank().getFluidInTank(0),milk(10000)),"balance");
        receipt.setItem(2,hand());
        player.setItemInHand(HAND,ItemStack.EMPTY);
    }
}
