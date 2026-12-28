package frontier.devtest;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.InvocationTargetException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/** K8 calls this with one actual serving still waiting. All tamper cases use detached copies. */
final class PotReserveF8 {
    private static final String KEY="FrontierPotReserve";
    private PotReserveF8() {}

    static void check(ServerLevel level,BlockPos pot,BlockPos store) {
        try { verify(level,pot,store); }
        catch (ReflectiveOperationException e) { throw new AssertionError("F8 adapter",e); }
    }

    private static void require(boolean valid,String message) {
        if (!valid) throw new AssertionError("F8 "+message);
    }

    private static void verify(ServerLevel level,BlockPos pot,BlockPos store) throws ReflectiveOperationException {
        var be=level.getBlockEntity(pot);
        var counter=level.getBlockEntity(store);
        require(be!=null && counter!=null,"missing kitchen");
        var stamp=counter.getPersistentData().getCompound(KEY).copy();
        require(stamp.hasUUID("Order")
                && stamp.getLong("Pot")==pot.asLong() && stamp.getLong("Store")==store.asLong(),"divergent receipts");
        var read=be.getClass().getMethod("getOutput");
        var output=read.invoke(be);
        require(output!=null,"no soup");
        var codec=Class.forName("net.dries007.tfc.common.recipes.outputs.PotOutput");
        var lookup=level.registryAccess();
        var write=codec.getMethod("write",HolderLookup.Provider.class,codec);
        var saved=(CompoundTag)write.invoke(null,lookup,output);
        require(saved.equals(be.saveCustomOnly(lookup).get("output"))
                && stamp.equals(counter.saveCustomOnly(lookup).getCompound("NeoForgeData").get(KEY)),
                "block save lost evidence");
        var loaded=codec.getMethod("read",HolderLookup.Provider.class,CompoundTag.class)
                .invoke(null,lookup,saved.copy());
        var soup=(ItemStack)loaded.getClass().getMethod("stack").invoke(loaded);
        require(soup.getCount()==1 && soup.has(DataComponents.CUSTOM_DATA) && saved.equals(write.invoke(null,lookup,loaded)),
                "TFC output round trip");
        var binding=Class.forName("frontier.KitchenAccess$Binding");
        var constructor=binding.getDeclaredConstructor(UUID.class,UUID.class,UUID.class,UUID.class,UUID.class,
                BlockPos.class,BlockPos.class,BlockPos.class,boolean.class);
        constructor.setAccessible(true);
        var source=constructor.newInstance(stamp.getUUID("Order"),stamp.getUUID("Town"),stamp.getUUID("Owner"),
                stamp.getUUID("Cook"),stamp.getUUID("Vacancy"),BlockPos.of(stamp.getLong("Core")),pot,store,true);
        var check=Class.forName("frontier.PotReserve").getDeclaredMethod("verify",ServerLevel.class,binding,
                CompoundTag.class,ItemStack.class);
        check.setAccessible(true);
        var state=check.invoke(null,level,source,stamp,soup);
        var accessor=state.getClass().getDeclaredMethod("date");
        accessor.setAccessible(true);
        long date=(long)accessor.invoke(state);
        require(date>=0 && date==stamp.getCompound("Original").getCompound("components").getCompound("tfc:food")
                .getLong("creation_date"),"original date lost");
        var missing=soup.copy();
        missing.remove(DataComponents.CUSTOM_DATA);
        var other=stamp.copy();
        other.putUUID("Order",UUID.randomUUID());
        var altered=soup.copy();
        Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,altered,date+24000000L);
        for (var pair:new Object[][]{{stamp,missing},{other,soup},{stamp,soup.copyWithCount(2)},{stamp,altered}}) {
            try {
                check.invoke(null,level,source,pair[0],pair[1]);
                throw new AssertionError("F8 accepted changed portion");
            } catch (InvocationTargetException rejected) {
                if (!(rejected.getCause() instanceof IllegalStateException)) throw rejected;
            }
        }

        // A real right-click, including NeoForge events. This separate bowl is never added to the kitchen.
        var visitor=new FakePlayer(level,new GameProfile(new UUID(13,8),"PotVisitor"));
        visitor.setPos(Vec3.atBottomCenterOf(pot.east()));
        var hand=InteractionHand.MAIN_HAND;
        var bowl=SupplyTest.item("tfc:ceramic/bowl");
        visitor.setItemInHand(hand,bowl);
        visitor.gameMode.useItemOn(visitor,level,bowl,hand,new BlockHitResult(Vec3.atCenterOf(pot),Direction.UP,pot,false));
        require(visitor.getItemInHand(hand)==bowl && bowl.getCount()==1 && output==read.invoke(be)
                && saved.equals(write.invoke(null,lookup,output))
                && stamp.equals(counter.getPersistentData().get(KEY)),"visitor stole the serving");
        System.out.println("FRONTIER F8 PASS order="+stamp.getUUID("Order")+" date="+date
                +" servings=1 codec=true foreign=blocked changed=blocked");
    }
}
