package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import com.google.gson.Gson;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemStackHandler;

/** Dedicated server check of the actual keep.nbt distributed with D1. No client scene or in-world export. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KeepTest {
    private static final String CREATE="com.simibubi.create.";
    private static final BlockPos BASE=new BlockPos(1605,200,1609);
    private static final BlockPos BOOK=BASE.offset(2,1,-1);
    private static ServerPlayer owner;
    private static FactoriaCoreBlockEntity core;
    private static BlockEntity gun;
    private static Container feed;
    private static ItemStackHandler inv;
    private static int t, finished, hold;
    private static UUID guest;
    private record Plan(Map<String,Integer> stock) {}

    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
    }
    private static Object field(String key) throws Exception { return gun.getClass().getField(key).get(gun); }
    private static void run() throws Exception {
        gun.getClass().getField("state").set(gun,field("state").getClass().getField("RUNNING").get(null));
    }
    @SuppressWarnings("unchecked")
    private static <T> void setComponent(ItemStack stack,String key,T value) throws Exception {
        var f=Class.forName(CREATE+"AllDataComponents").getField("SCHEMATIC_"+key).get(null);
        if (f instanceof java.util.function.Supplier<?> ref) f=ref.get();
        stack.set((DataComponentType<T>)f,value);
    }

    private static void setup(ServerLevel level) throws Exception {
        StandCalendar.set(level,6000);
        level.setWeatherParameters(12000,0,false,false);
        for (var p:BlockPos.betweenClosed(BASE.offset(-4,-1,-8),BASE.offset(10,-1,6)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,0,1),BASE.offset(6,0,6)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:BlockPos.betweenClosed(BASE,BASE.offset(6,5,-6))) check(level.isEmptyBlock(p),"empty plot");
        owner=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"PostOwner"));
        owner.setPos(Vec3.atBottomCenterOf(BOOK.south(3)));
        owner.setYRot(180);
        var stack=new ItemStack(Frontier.CORE_ITEM.get());
        owner.setItemInHand(InteractionHand.MAIN_HAND,stack);
        var hit=new BlockHitResult(Vec3.atCenterOf(BOOK),Direction.UP,BOOK,false);
        check(Frontier.CORE_ITEM.get().place(new BlockPlaceContext(owner,InteractionHand.MAIN_HAND,stack,hit)).consumesAction(),"book");
        core=(FactoriaCoreBlockEntity)level.getBlockEntity(BOOK);
        check(owner.getUUID().equals(core.owner()) && !core.isActivePost(),"owner");
        var blueprint=(ItemStack)Class.forName(CREATE+"content.schematics.SchematicItem")
                .getMethod("create",Level.class,String.class,String.class).invoke(null,level,"keep.nbt","frontier_d1");
        setComponent(blueprint,"DEPLOYED",true);
        setComponent(blueprint,"ANCHOR",BASE.north(6));
        var pos=BASE.offset(-2,0,3);
        level.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:schematicannon")).defaultBlockState(),3);
        level.setBlock(pos.west(),Blocks.BARREL.defaultBlockState(),3);
        gun=level.getBlockEntity(pos);
        feed=(Container)level.getBlockEntity(pos.west());
        inv=(ItemStackHandler)field("inventory");
        int slot=0, total=0;
        var plan=new Gson().fromJson(Files.readString(Path.of("keep.json")),Plan.class);
        for(var e:plan.stock().entrySet()) {
            var batch=new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(e.getKey())).orElseThrow(),e.getValue());
            total+=batch.getCount();
            while(!batch.isEmpty()) feed.setItem(slot++,batch.split(batch.getMaxStackSize()));
        }
        check(total==167,"bill");
        feed.setChanged();
        gun.getClass().getMethod("findInventories").invoke(gun);
        check(!(boolean)field("hasCreativeCrate") && ((Set<?>)field("attachedInventories")).size()==1,"physical supply");
        gun.getClass().getField("skipMissing").set(gun,false);
        gun.getClass().getField("replaceMode").set(gun,0);
        gun.getClass().getField("replaceBlockEntities").set(gun,false);
        inv.insertItem(4,new ItemStack(Items.GUNPOWDER,4),false);
        inv.insertItem(0,blueprint,false);
        System.out.println("Wave3 keep start owner="+core.owner()+" stock="+plan.stock());
        run();
    }
    @SubscribeEvent public static void onTick(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("frontier.wave3.keep") || t<0) return;
        var level=event.getServer().overworld();
        try {
            if (++t==1) level.setChunkForced(100,100,true);
            if (t<60) return;
            if (t==60) { setup(level); return; }
            check(t<3000,"timeout");
            if (t%200==0) System.out.println("Wave3 keep t="+t+" state="+field("statusMsg"));
            if (finished==0) {
                if (field("state").toString().equals("PAUSED") && field("statusMsg").equals("ready")) run();
                if (field("statusMsg").equals("finished") && ((List<?>)field("flyingBlocks")).isEmpty()) finished=t;
                else check(!field("state").toString().equals("STOPPED"),field("statusMsg").toString());
                return;
            }
            if (t==finished+80) {
                check(feed.isEmpty() && !inv.getStackInSlot(1).isEmpty() && inv.getStackInSlot(4).getCount()<4,"materials");
                check(core==level.getBlockEntity(BOOK) && owner.getUUID().equals(core.owner())
                        && core.isActivePost() && core.postPalette().size()==170,"recognition");
                System.out.println("Wave3 keep PRINT PASS t="+t+" powder="+(4-inv.getStackInSlot(4).getCount())
                        +" owner="+core.owner()+" stock=0 cells=170");
                level.players().add(owner);
                core.setMarketZone(MarketZone.fromCorners(BASE.offset(0,0,2),BASE.offset(6,0,6),BOOK));
                core.setSchedule(level.getGameTime()+48000,level.getGameTime()+5);
            }
            if (t<=finished+80) return;
            for (var n:core.activeNpcs()) if (VisitorRules.isGuest(n.role())) {
                var mob=level.getEntity(n.uuid());
                if (mob==null) continue;
                if (guest==null) {
                    guest=mob.getUUID();
                    System.out.println("Wave3 keep guest="+guest+" position="+mob.position());
                }
                if (guest.equals(mob.getUUID())) hold=mob.onGround()
                    && mob.distanceToSqr(Vec3.atBottomCenterOf(core.postLayout().customer()))<.1225 ? hold+1 : 0;
            }
            if (hold<40) { check(t<finished+340,"arrival"); return; }
            System.out.println("Wave3 keep ARRIVAL PASS t="+t+" guest="+guest+" hold="+hold);
        } catch(Throwable ex) {
            System.out.println("Wave3 keep FAIL t="+t+" "+ex);
            ex.printStackTrace();
        }
        if(owner!=null) level.players().remove(owner);
        t=-1;
        event.getServer().halt(false);
    }
}
