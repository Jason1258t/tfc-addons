package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Frontier;
import frontier.LandBook;
import frontier.MilkVat;
import java.util.Arrays;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** One disposable chunk, two server processes. Inputs are fixtures. Every transfer is a real bucket click. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MilkVatT18 {
    private static final String LOG="FRONTIER VAT18 ", BUCKET="tfc:wooden_bucket";
    private static final String[] MILK={"minecraft:milk","firmalife:goat_milk","firmalife:yak_milk","minecraft:milk"};
    private static final int[] WIDTH={1,2,3,3}, SIZE={2,12,36,45};
    private static final BlockPos SITE=new BlockPos(1602,190,1602), CHEST=SITE.offset(4,0,4);
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static final UUID OWNER=new UUID(18,9011);
    private static MilkVatT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final boolean resume;
    private ServerPlayer owner,other;
    private ChestBlockEntity chest;
    private boolean forced;
    private int ticks;

    private MilkVatT18(ServerLevel level,boolean resume) {
        this.level=level;
        this.resume=resume;
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-vat18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (run!=null || !result.equals("IDLE")) return 0;
            run=new MilkVatT18(c.getSource().getServer().overworld(),action.equals("resume"));
            result="RUNNING "+action;
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return 1;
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
            if (run.ticks<30) return;
            if (run.ticks==30) run.begin();
            if (run.ticks<34) {
                int i=run.ticks-30;
                if (run.resume) run.withdraw(i);
                else run.build(i);
                return;
            }
            if (run.resume) run.replace();
            else run.damage();
            result=run.resume ? "PASS restored=4 repaired=true buckets=13 identity=changed"
                    : "PASS capacities=10,60,180,225 milk=3 full=blocked damaged=locked";
        } catch (RuntimeException | LinkageError | AssertionError error) {
            error.printStackTrace();
            result="ASSERTFAIL "+error;
        }
        if (run.forced) run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,false);
        System.out.println(LOG+result);
        run=null;
    }

    private static void require(boolean ok,String message) {if (!ok) throw new AssertionError(message);}
    private static BlockPos tap(int i) {return SITE.offset(7*(i%2),0,7*(i/2));}
    private MilkVat vat(int i) {return (MilkVat)level.getBlockEntity(tap(i));}
    private static ItemStack item(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow());
    }
    private static FluidStack fluid(String id,int amount) {
        return new FluidStack(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(id)).orElseThrow(),amount);
    }
    private static ItemStack bucket(String id) {
        var stack=item(BUCKET);
        if (!id.isEmpty()) require(stack.getCapability(Capabilities.FluidHandler.ITEM)
                .fill(fluid(id,1000),EXECUTE)==1000,"bucket fixture "+id);
        return stack;
    }
    private static void checkBucket(ItemStack stack,String id) {
        require(stack.getCount()==1 && stack.is(item(BUCKET).getItem()),"wooden bucket "+stack);
        var actual=stack.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0);
        require(id.isEmpty()?actual.isEmpty():FluidStack.matches(actual,fluid(id,1000)),"bucket "+id+" got "+actual);
    }

    private void recipe(String result,int width,String... keys) {
        var grid=CraftingInput.of(width,keys.length/width,Arrays.stream(keys)
                .map(k->k.isEmpty()?ItemStack.EMPTY:item(k)).toList());
        var found=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        require(found.id().toString().equals(result)
                && ItemStack.matches(found.value().assemble(grid,level.registryAccess()),item(result)),"recipe "+found.id());
    }

    private void begin() {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"VatOwner"));
        other=FakePlayerFactory.get(level,new GameProfile(new UUID(18,9012),"VatVisitor"));
        if (!resume) {
            if (ModList.get().isLoaded("tfc_ie_addon")) {
                String p="tfc:wood/planks/oak",a="tfc_ie_addon:metal/sheet/aluminum";
                recipe("frontier:milk_vat_section",3,"",p,"",p,a,p,"",p,"");
                recipe("frontier:milk_vat",1,"tfc:metal/rod/bronze","frontier:milk_vat_section",a);
                System.out.println(LOG+"recipes=2 sheet="+a);
            } else System.out.println(LOG+"recipes=UNVERIFIED missing=tfc_ie_addon");
            require(level.isEmptyBlock(CHEST),"occupied chest site");
            level.setBlockAndUpdate(CHEST.below(),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(CHEST,Blocks.CHEST.defaultBlockState());
        }
        chest=(ChestBlockEntity)level.getBlockEntity(CHEST);
        require(chest!=null,"storage missing");
    }

    private void place(BlockPos pos,ItemStack material) {
        require(level.isEmptyBlock(pos),"occupied "+pos);
        var block=material.getItem();
        owner.setPos(Vec3.atBottomCenterOf(pos.north(2)));
        owner.setShiftKeyDown(true);
        owner.setItemInHand(HAND,material);
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(pos),Direction.UP,pos.below(),false);
        var response=owner.gameMode.useItemOn(owner,level,material,HAND,hit);
        owner.setShiftKeyDown(false);
        require(response.consumesAction() && owner.getMainHandItem().isEmpty()
                && level.getBlockState(pos).getBlock().asItem()==block,"placement "+pos+" "+response);
    }

    private void click(int i,ServerPlayer actor,ItemStack held,boolean success) {
        var pos=tap(i);
        actor.setPos(Vec3.atBottomCenterOf(pos.north(2)));
        actor.setItemInHand(HAND,held);
        var before=held.copy();
        var milk=vat(i).tank().getFluidInTank(0);
        var hit=new BlockHitResult(Vec3.atCenterOf(pos).add(0,0,-.5),Direction.NORTH,pos,false);
        var result=actor.gameMode.useItemOn(actor,level,held,HAND,hit);
        if (success) require(result.consumesAction(),"use "+i+" "+before+" "+result);
        else require(!result.consumesAction() && ItemStack.matches(before,actor.getMainHandItem())
                && FluidStack.matches(milk,vat(i).tank().getFluidInTank(0)),"blocked transfer "+i+" "+result);
    }

    private void state(int i,int buckets,boolean active) {
        var vat=vat(i);
        int size=active?SIZE[i]:0;
        var tank=vat.tank();
        require(vat.owner().equals(OWNER) && !vat.identity().equals(LandBook.NONE)
                && vat.identity().equals(chest.getPersistentData().getUUID("Tap"+i)),"owner or identity "+i);
        require(vat.sections().size()==size && vat.capacity()==size*5000 && tank.getTankCapacity(0)==size*5000,
                "shape "+i+" size "+vat.sections().size()+" capacity "+vat.capacity());
        var actual=tank.getFluidInTank(0);
        require(buckets==0?actual.isEmpty():FluidStack.matches(actual,fluid(MILK[i],buckets*1000)),
                "stored "+i+" expected "+buckets+" actual "+actual);
        if (!actual.isEmpty()) actual.shrink(1000);
        require(tank.getFluidInTank(0).getAmount()==buckets*1000,"mutable observation");
        var one=fluid(MILK[i],1000);
        require(tank.fill(one,SIMULATE)==(size*5>buckets?1000:0) && tank.fill(one,EXECUTE)==0
                && tank.drain(one,EXECUTE).isEmpty() && tank.drain(1000,EXECUTE).isEmpty()
                && tank.fill(fluid("minecraft:water",1000),SIMULATE)==0
                && tank.fill(fluid(MILK[i],500),SIMULATE)==0
                && level.getCapability(Capabilities.FluidHandler.BLOCK,tap(i),Direction.NORTH)==null,"probe "+i);
    }

    private void build(int i) {
        var p=tap(i);
        for (int y=0;y<i+2;y++) for (int x=0;x<WIDTH[i];x++) for (int z=0;z<WIDTH[i];z++) {
            var q=p.offset(x,y,z);
            if (y==0) level.setBlockAndUpdate(q.below(),Blocks.STONE.defaultBlockState());
            place(q,item(q.equals(p)?"frontier:milk_vat":"frontier:milk_vat_section"));
        }
        chest.getPersistentData().putUUID("Tap"+i,vat(i).identity());
        chest.setChanged();
        state(i,0,true);
        click(i,owner,ItemStack.EMPTY,true);
        click(i,other,bucket(MILK[i]),false);
        click(i,owner,bucket("minecraft:water"),false);
        for (int n=1;n<=(i==0?10:1);n++) {
            click(i,owner,bucket(MILK[i]),true);
            checkBucket(owner.getMainHandItem(),"");
            state(i,n,true);
        }
        click(i,other,bucket(""),false);
        click(i,owner,bucket(i==0?MILK[i]:MILK[(i+1)%3]),false);
    }

    private ItemStack breakForDrop(BlockPos pos) {
        owner.setPos(Vec3.atBottomCenterOf(pos.north(2)));
        owner.setItemInHand(HAND,item("tfc:metal/pickaxe/wrought_iron"));
        var block=level.getBlockState(pos).getBlock();
        require(owner.gameMode.destroyBlock(pos) && level.isEmptyBlock(pos),"break "+pos);
        var drops=level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(.5));
        require(drops.size()==1 && drops.getFirst().getItem().is(block.asItem())
                && drops.getFirst().getItem().getCount()==1,"loot at "+pos+" "+drops);
        var drop=drops.getFirst();
        var stack=drop.getItem();
        drop.discard();
        return stack;
    }

    private void damage() {
        var ids=new HashSet<UUID>();
        for (int i=0;i<4;i++) require(ids.add(vat(i).identity()),"shared identity");
        var extra=tap(3).west();
        level.setBlockAndUpdate(extra.below(),Blocks.STONE.defaultBlockState());
        place(extra,item("frontier:milk_vat"));
        state(3,1,false);
        require(((MilkVat)level.getBlockEntity(extra)).capacity()==0,"double tap");
        chest.setItem(20,breakForDrop(extra));
        state(3,1,true);
        chest.setItem(21,breakForDrop(tap(0).above()));
        state(0,10,false);
        click(0,owner,bucket(""),false);
        owner.setItemInHand(HAND,item("tfc:metal/pickaxe/wrought_iron"));
        var tool=owner.getMainHandItem().copy();
        var original=vat(0);
        require(!owner.gameMode.destroyBlock(tap(0)) && level.getBlockEntity(tap(0))==original
                && ItemStack.matches(tool,owner.getMainHandItem())
                && level.getEntitiesOfClass(ItemEntity.class,new AABB(tap(0)).inflate(.5)).isEmpty(),
                "nonempty tap removed, dropped or damaged tool");
        state(0,10,false);
    }

    private void withdraw(int i) {
        if (i==0) {
            state(i,10,false);
            place(tap(i).above(),chest.removeItemNoUpdate(21));
        }
        int count=i==0?10:1;
        state(i,count,true);
        for (int n=0;n<count;n++) {
            click(i,owner,bucket(""),true);
            checkBucket(owner.getMainHandItem(),MILK[i]);
            chest.setItem((i==0?n:9+i),owner.getMainHandItem());
            owner.setItemInHand(HAND,ItemStack.EMPTY);
            state(i,count-1-n,true);
        }
        click(i,owner,bucket(""),false);
    }

    private void replace() {
        for (int n=0;n<13;n++) checkBucket(chest.getItem(n),MILK[n<10?0:n-9]);
        var old=vat(0).identity();
        place(tap(0),breakForDrop(tap(0)));
        require(!old.equals(vat(0).identity()) && vat(0).capacity()==10000
                && vat(0).tank().getFluidInTank(0).isEmpty(),"tap reused source identity");
    }
}
