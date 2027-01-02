package frontier;

import frontier.SettlementRoster.Town;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** A hungry resident considers only counters explicitly opened in this town. No world scan or movement. */
final class LunchChoice {
    record Candidate(UUID cook,BlockPos store,boolean refill) {}

    private LunchChoice() {}

    static boolean eligible(String role,String work) {
        return ("artisan".equals(role) || "winemaker".equals(role) || "builder".equals(role)) && "minecraft:chest".equals(work)
                && SettlementRoles.get().contains(role);
    }

    static UUID order(UUID town,UUID worker,long window) {
        return UUID.nameUUIDFromBytes(("frontier:municipal-lunch/"+town+"/"+worker+"/"+window)
                .getBytes(StandardCharsets.UTF_8));
    }

    static UUID privateOrder(UUID town,UUID worker,long window) {
        return UUID.nameUUIDFromBytes(("frontier:private-lunch/"+town+"/"+worker+"/"+window)
                .getBytes(StandardCharsets.UTF_8));
    }

    static Candidate select(List<Candidate> options,BlockPos start,Predicate<Candidate> ready) {
        var priority=Comparator.comparing(Candidate::refill).reversed()
                .thenComparingInt(c->start.distManhattan(c.store()))
                .thenComparing(Candidate::store).thenComparing(Candidate::cook);
        return options.stream().distinct().sorted(priority).filter(ready).findFirst().orElseThrow(()->
                new IllegalArgumentException("Нет открытого прилавка с доступным обедом и подходом"));
    }

    static Candidate find(ServerPlayer owner,Town town,UUID worker,Function<ChestBlockEntity,CourierAccess> access) {
        return find(owner,town,worker,access,null);
    }

    static Candidate find(ServerPlayer owner,Town town,UUID worker,Function<ChestBlockEntity,CourierAccess> access,
                          MealClaims.Claim claim) {
        var level=owner.serverLevel();
        var core=BlockPos.of(town.core());
        var diner=level.getEntity(worker);
        if (diner==null) throw new IllegalArgumentException("Покупатель недоступен");
        var options=new ArrayList<Candidate>();
        for (var counter:DiningRoom.list(level,town.id())) {
            var store=counter.store();
            if (claim!=null && (!claim.cook().equals(counter.cook()) || !claim.store().equals(store))) continue;
            if (level.getChunkSource().getChunkNow(store.getX()>>4,store.getZ()>>4)==null) continue;
            boolean refill=Supper.reserveAt(owner,core,counter.cook(),store)!=null;
            options.add(new Candidate(counter.cook(),store,refill));
        }
        return select(options,diner.blockPosition(),c->{
            try {
                var store=c.store();
                if (!DiningRoom.open(level,town.id(),c.cook(),store)
                        || !level.getBlockState(store).is(Blocks.CHEST)
                        || !(level.getBlockEntity(store) instanceof ChestBlockEntity chest)) return false;
                var front=store.relative(chest.getBlockState().getValue(ChestBlock.FACING));
                if (!level.hasChunkAt(front) || !level.getBlockState(front).isAir()
                        || !level.getBlockState(front.above()).isAir()) return false;
                var route=access.apply(chest);
                var mob=route.mob();
                if (diner!=mob || mob.isUsingItem() || !mob.getMainHandItem().isEmpty()) return false;
                var ready=KitchenReadiness.orders(owner,core,c.cook(),store);
                if (!ready.canPrepare() || !ready.route()
                        || !PostRoute.reaches(level,mob,core.atY(store.getY()),front)) return false;
                var cook=level.getEntity(c.cook());
                var point=DiningRoom.registered(level,store);
                return cook!=null && point!=null && KitchenReadiness.cookRoute(level,core,cook.blockPosition(),store,point.pot());
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                // A closed, unreachable or spoiled counter cannot prevent a second restaurant serving the meal.
                return false;
            }
        });
    }
}
