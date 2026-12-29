package frontier.devtest;

import java.util.HashSet;
import java.util.UUID;
import java.util.List;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Stand only. The caller transfers the real four-piece sale stack. The brass rod and amethyst powder are fixtures. */
public final class HomeGlassProbe {
    private HomeGlassProbe() {}

    private static void check(boolean ok,String message) {
        if (!ok) throw new IllegalStateException("HOME18 GLASS "+message);
    }

    public static ItemStack cut(ServerPlayer player,BlockPos start,ItemStack poured) {
        var level=player.serverLevel();
        var inv=player.getInventory();
        var glass=ResourceLocation.parse("tfc:poured_glass");
        var input=BuiltInRegistries.ITEM.getOptional(glass).orElseThrow(()->new IllegalStateException("Missing item "+glass));
        var block=BuiltInRegistries.BLOCK.getOptional(glass).orElseThrow(()->new IllegalStateException("Missing block "+glass));
        var sawId=ResourceLocation.parse("tfc:gem_saw");
        var grid=CraftingInput.of(2,1,List.of(SupplyTest.item("tfc:metal/rod/brass"),SupplyTest.item("tfc:powder/amethyst")));
        var recipe=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        var saw=recipe.value().assemble(grid,level.registryAccess());
        check(saw.getCount()==1 && BuiltInRegistries.ITEM.getKey(saw.getItem()).equals(sawId)
                && saw.getDamageValue()==0,"unexpected saw recipe "+recipe.id());
        System.out.println("FRONTIER HOME18 SAW recipe="+recipe.id()+" result="+sawId);
        var tag=TagKey.create(Registries.BLOCK,ResourceLocation.parse("tfc:mineable/glass_saw"));
        var pane=Items.GLASS_PANE;
        var hand=InteractionHand.MAIN_HAND;
        check(player instanceof FakePlayer && level.getServer().isSameThread() && player.isAlive()
                && player.gameMode.getGameModeForPlayer()==GameType.SURVIVAL && player.mayBuild()
                && !player.getAbilities().instabuild && player.getMainHandItem().isEmpty(),"survival and empty hand required");
        check(input instanceof BlockItem item && item.getBlock()==block && block.asItem()==input
                && poured.is(input) && poured.getCount()==4 && inv.countItem(input)==0 && inv.countItem(pane)==0
                && inv.items.stream().filter(ItemStack::isEmpty).count()>=2,"expected detached sale of four "+glass);
        check(saw.isDamageableItem() && block.defaultBlockState().is(tag) && saw.isCorrectToolForDrops(block.defaultBlockState()),
                "loaded glass saw tag or tool rule differs");
        var area=new AABB(start).minmax(new AABB(start.east(3))).inflate(.5);
        check(level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),"unrelated item at cutting table");
        for (int i=0;i<4;i++) {
            var p=start.east(i);
            check(level.hasChunkAt(p) && level.isEmptyBlock(p) && level.mayInteract(player,p)
                    && level.mayInteract(player,p.below()) && block.defaultBlockState().canSurvive(level,p)
                    && player.canInteractWithBlock(p,0),"support or access "+p);
        }

        player.setItemInHand(hand,poured);
        for (int i=0;i<4;i++) {
            var p=start.east(i);
            var hit=new BlockHitResult(Vec3.atBottomCenterOf(p),Direction.UP,p.below(),false);
            var placement=player.gameMode.useItemOn(player,level,player.getMainHandItem(),hand,hit);
            check(placement.consumesAction() && level.getBlockState(p).is(block)
                    && poured.getCount()==3-i && inv.countItem(input)==3-i,"placement "+i+" "+placement+" "+p);
        }
        check(poured.isEmpty() && player.getMainHandItem().isEmpty() && inv.countItem(pane)==0
                && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),"unexpected placement residue");

        player.setItemInHand(hand,saw);
        var drops=new HashSet<UUID>();
        for (int i=0;i<4;i++) {
            var p=start.east(i);
            var state=level.getBlockState(p);
            check(state.is(block) && state.is(tag) && player.getMainHandItem()==saw && saw.isCorrectToolForDrops(state)
                    && state.canHarvestBlock(level,p,player),"harvest denied "+p);
            check(player.gameMode.destroyBlock(p) && level.isEmptyBlock(p),"break failed "+p);
            var spawned=level.getEntitiesOfClass(ItemEntity.class,area);
            check(spawned.size()==1,"expected one physical item at "+p+" got "+spawned);
            var drop=spawned.getFirst();
            check(drop.isAlive() && level.getEntity(drop.getUUID())==drop && drops.add(drop.getUUID())
                    && drop.distanceToSqr(Vec3.atCenterOf(p))<1 && drop.getItem().is(pane)
                    && drop.getItem().getCount()==1 && (drop.getTarget()==null || drop.getTarget().equals(player.getUUID())),
                    "unexpected drop "+drop.getItem()+" at "+drop.position());
            // This synchronous probe skips the pickup timer. Loot and pickup hooks still run.
            drop.setNoPickUpDelay();
            drop.playerTouch(player);
            check(drop.isRemoved() && inv.countItem(pane)==i+1 && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),
                    "pickup failed "+p);
        }
        check(drops.size()==4 && !saw.isEmpty() && saw.getDamageValue()>0 && player.getMainHandItem()==saw,
                "unexpected saw wear "+saw.getDamageValue());
        int slot=0;
        while (slot<inv.items.size() && !inv.getItem(slot).is(pane)) slot++;
        check(slot<inv.items.size() && inv.getItem(slot).getCount()==4
                && inv.getItem(slot).getComponentsPatch().isEmpty(),"expected one unmodified stack");
        var panes=inv.removeItemNoUpdate(slot);
        inv.setItem(slot,inv.removeItemNoUpdate(inv.selected));
        inv.setChanged();
        check(player.getMainHandItem().isEmpty() && inv.getItem(slot)==saw && inv.countItem(input)==0
                && inv.countItem(pane)==0 && panes.is(pane) && panes.getCount()==4,"inventory balance");
        for (int i=0;i<4;i++) check(level.isEmptyBlock(start.east(i)),"block residue "+i);
        System.out.println("FRONTIER HOME18 GLASS PASS poured=4 placed=4 drops="+drops.size()
                +" panes="+panes.getCount()+" remaining=0 saw="+sawId+" damage="+saw.getDamageValue()
                +" pickupDelaySkipped=true");
        return panes;
    }
}
