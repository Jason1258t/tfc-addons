package frontier;

import com.mojang.authlib.GameProfile;
import frontier.KitchenAccess.Binding;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/** One remaining TFC SoupOutput. The receipts are evidence, never a source of food. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class PotReserve {
    private static final String KEY="FrontierPotReserve";
    private static final String OUTPUT="net.dries007.tfc.common.recipes.SoupPotRecipe$SoupOutput";
    private static final ThreadLocal<Use> permitted=new ThreadLocal<>();
    private record Use(FakePlayer actor,BlockEntity pot,ItemStack bowl) {}
    record State(UUID order,long date,boolean rotten) {}
    private PotReserve() {}

    private static void require(boolean valid) {
        if (!valid) throw new IllegalStateException("Сверьте котелок, остаток супа и квитанцию кухни");
    }

    private static boolean loaded(ServerLevel level,BlockPos pos,BlockEntity actual) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null
                && !actual.isRemoved() && level.getBlockEntity(pos)==actual;
    }

    private static void bound(ServerLevel level,Binding b,KitchenAccess a) {
        require(level.getServer().isSameThread() && b.local() && b.cook().equals(a.npc().getUUID())
                && loaded(level,b.pot(),a.pot()) && loaded(level,b.store(),a.store())
                && KitchenAccess.titled(b,a.store().getPersistentData()));
    }

    private static ItemStack output(BlockEntity pot) {
        var result=DairyTfc.read(pot,"getOutput");
        if (result==null || !result.getClass().getName().equals(OUTPUT)) return ItemStack.EMPTY;
        return (ItemStack)DairyTfc.read(result,"stack");
    }

    /** A single surviving half also blocks a new batch, even when a kitchen journal is missing. */
    static boolean present(KitchenAccess a) {
        return a.store().getPersistentData().contains(KEY)
                || output(a.pot()).getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains(KEY);
    }

    private static boolean plain(ItemStack bowl) {
        return bowl.getCount()==1 && KitchenTfc.is(bowl,KitchenTfc.BOWL) && bowl.getComponentsPatch().isEmpty();
    }

    private static void portion(ItemStack soup) {
        require(soup.getCount()==1 && KitchenTfc.is(soup,KitchenTfc.SOUP));
        var bowl=BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(ResourceLocation.parse("tfc:bowl")).orElseThrow();
        var component=soup.get(bowl);
        require(component!=null && plain((ItemStack)DairyTfc.read(component,"stack")));
    }

    private static CompoundTag receipt(ServerLevel level,Binding b,UUID seal,CompoundTag original) {
        var tag=new CompoundTag();
        tag.putUUID("Seal",seal);
        tag.putUUID("Order",b.order());
        tag.putUUID("Town",b.town());
        tag.putUUID("Owner",b.owner());
        tag.putUUID("Cook",b.cook());
        tag.putUUID("Vacancy",b.vacancy());
        tag.putString("Level",level.dimension().location().toString());
        tag.putLong("Core",b.core().asLong());
        tag.putLong("Pot",b.pot().asLong());
        tag.putLong("Store",b.store().asLong());
        tag.put("Original",original);
        return tag;
    }

    // TFCBlockEntity.saveAdditional/loadAdditional omit vanilla super calls in 4.2.9.
    // Only the real output stack survives pot reload. The full receipt belongs to the vanilla chest.
    private static CustomData seal(UUID id,UUID order,long date) {
        var link=new CompoundTag();
        link.putUUID("Seal",id);
        link.putUUID("Order",order);
        link.putLong("Created",date);
        var data=new CompoundTag();
        data.put(KEY,link);
        return CustomData.of(data);
    }

    /** Call synchronously after serving the first bowl. TFC has already set BOWL on both halves. */
    static State mark(ServerLevel level,Binding b,KitchenAccess a,ItemStack firstBowl) {
        bound(level,b,a);
        var soup=output(a.pot());
        portion(soup);
        require(!soup.has(DataComponents.CUSTOM_DATA) && !a.store().getPersistentData().contains(KEY));
        var original=KitchenReadiness.detached(level,soup);
        require(CourierFood.inspect(original,CourierFood.NONE)==CourierFood.State.FRESH);
        var image=(CompoundTag)original.save(level.registryAccess());
        long date=CourierFood.date(image);
        require(date>=0);
        if (firstBowl!=null) {
            portion(firstBowl);
            require(image.equals(KitchenReadiness.detached(level,firstBowl).save(level.registryAccess())));
        }
        var seal=UUID.randomUUID();
        var tag=receipt(level,b,seal,image);
        soup.set(DataComponents.CUSTOM_DATA,seal(seal,b.order(),date));
        a.store().getPersistentData().put(KEY,tag);
        a.pot().setChanged();
        a.store().setChanged();
        return new State(b.order(),date,false);
    }

    static State mark(ServerLevel level,Binding b,KitchenAccess a) {
        return mark(level,b,a,null);
    }

    private static State verify(ServerLevel level,Binding b,CompoundTag receipt,ItemStack soup) {
        portion(soup);
        require(receipt.hasUUID("Seal"));
        var id=receipt.getUUID("Seal");
        var original=receipt.getCompound("Original");
        long date=CourierFood.date(original);
        require(date>=0 && receipt.equals(receipt(level,b,id,original))
                && seal(id,b.order(),date).equals(soup.get(DataComponents.CUSTOM_DATA)));
        // The stream codec preserves the raw date. Let TFC age two detached images, including ingredients.
        var expected=ItemStack.parse(level.registryAccess(),original.copy()).orElse(ItemStack.EMPTY);
        var actual=KitchenReadiness.detached(level,soup);
        actual.remove(DataComponents.CUSTOM_DATA);
        var state=CourierFood.inspect(expected,date);
        require((state==CourierFood.State.FRESH || state==CourierFood.State.SPOILED)
                && CourierFood.inspect(actual,date)==state
                && expected.save(level.registryAccess()).equals(actual.save(level.registryAccess())));
        return new State(b.order(),date,state==CourierFood.State.SPOILED);
    }

    static State inspect(ServerLevel level,Binding b,KitchenAccess a) {
        bound(level,b,a);
        var store=a.store().getPersistentData();
        var soup=output(a.pot());
        if (!store.contains(KEY)) {
            require(!soup.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains(KEY));
            return null;
        }
        return verify(level,b,store.getCompound(KEY),soup);
    }

    static boolean serve(ServerLevel level,Binding b,KitchenAccess a,ArrayList<ItemStack> cargo,boolean spoiled) {
        return serve(level,b,a,cargo,spoiled,null);
    }

    /** The caller owns the kitchen lock and one physical bowl. All items return to cargo, even on failure. */
    static boolean serve(ServerLevel level,Binding b,KitchenAccess a,ArrayList<ItemStack> cargo,boolean spoiled,
                         ServerPlayer owner) {
        var state=inspect(level,b,a);
        require(state!=null && state.rotten()==spoiled && cargo.size()==1 && plain(cargo.getFirst())
                && permitted.get()==null);
        var center=Vec3.atCenterOf(b.pot());
        if (owner!=null) {
            require(spoiled && owner.serverLevel()==level && owner.getUUID().equals(b.owner()) && owner.isAlive()
                    && !owner.isSpectator() && owner.mayBuild() && owner.distanceToSqr(center)<=25
                    && level.mayInteract(owner,b.pot()) && CourierAccess.permitted(level,owner,new BlockPos[]{b.pot()}));
        } else require(a.npc().isAlive() && a.npc().distanceToSqr(center)<=9);
        var tag=a.store().getPersistentData().getCompound(KEY).copy();
        var who=owner==null ? "cook/"+b.cook() : "discard/"+b.owner();
        var id=UUID.nameUUIDFromBytes(("frontier:"+who).getBytes(StandardCharsets.UTF_8));
        var player=new FakePlayer(level,new GameProfile(id,"FrontierCook"));
        player.setPos(owner==null ? a.npc().position() : owner.position());
        require(!player.getAbilities().instabuild && player.getInventory().isEmpty());
        var hand=InteractionHand.MAIN_HAND;
        var hit=new BlockHitResult(center,Direction.UP,b.pot(),false);
        var bowl=cargo.removeFirst();
        try {
            player.setItemInHand(hand,bowl);
            permitted.set(new Use(player,a.pot(),bowl));
            player.gameMode.useItemOn(player,level,player.getMainHandItem(),hand,hit);
        } finally {
            permitted.remove();
            var inv=player.getInventory();
            for (int i=0;i<inv.getContainerSize();i++)
                if (!inv.getItem(i).isEmpty()) cargo.add(inv.removeItemNoUpdate(i));
            a.pot().setChanged();
        }
        bound(level,b,a);
        require(cargo.size()==1 && tag.equals(a.store().getPersistentData().get(KEY)));
        var item=cargo.getFirst();
        if (plain(item)) {
            require(state.equals(inspect(level,b,a)));
            return false;
        }
        require(DairyTfc.read(a.pot(),"getOutput")==null && state.equals(verify(level,b,tag,item)));
        item.remove(DataComponents.CUSTOM_DATA);
        a.store().getPersistentData().remove(KEY);
        a.pot().setChanged();
        a.store().setChanged();
        return true;
    }

    private static BlockEntity protectedPot(ServerLevel level,BlockPos pos) {
        if (!level.hasChunkAt(pos)) return null;
        var pot=level.getBlockEntity(pos);
        if (pot==null || !pot.getClass().getName().equals("net.dries007.tfc.common.blockentities.PotBlockEntity"))
            return null;
        return output(pot).getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains(KEY) ? pot : null;
    }

    @SubscribeEvent public static void interact(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var pot=protectedPot(level,event.getPos());
        if (pot==null) return;
        var use=permitted.get();
        if (use==null || use.actor()!=event.getEntity() || use.pot()!=pot
                || event.getHand()!=InteractionHand.MAIN_HAND || use.bowl()!=event.getItemStack()) event.setCanceled(true);
    }

    @SubscribeEvent public static void broken(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && protectedPot(level,event.getPos())!=null)
            event.setCanceled(true);
    }
}
