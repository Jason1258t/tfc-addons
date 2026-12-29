package frontier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Supplier;
import frontier.CourierOrder.Port;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** One local purchase for one private delivery. A quote is not inventory. */
public final class SupplyOrder {
    private SupplyOrder() {}

    record Purchase(UUID farmer, UUID lot, String item, long unit, long ceiling) {
        Purchase {
            if (unit <= 0 || unit > ceiling || ceiling > 100_000_000L || !valid(item))
                throw new IllegalArgumentException("Проверьте товар и предел цены за единицу");
        }

        CompoundTag write() {
            var tag = new CompoundTag();
            tag.putUUID("Farmer", farmer);
            tag.putUUID("Lot", lot);
            tag.putString("Item", item);
            tag.putLong("Unit", unit);
            tag.putLong("Ceiling", ceiling);
            return tag;
        }

        static Purchase read(CompoundTag tag) {
            return new Purchase(tag.getUUID("Farmer"), tag.getUUID("Lot"), tag.getString("Item"),
                    tag.getLong("Unit"), tag.getLong("Ceiling"));
        }
    }

    static boolean valid(String item) {
        return item != null && item.length() <= 256 && item.indexOf(':') > 0 && ResourceLocation.tryParse(item) != null;
    }

    record Bid(UUID farmer, FreeFarmCounter.Offer offer) {
        boolean matches(String item, int count, long ceiling) {
            return offer.price() > 0 && offer.price() <= ceiling && count > 0 && count <= offer.available()
                    && !offer.item().isEmpty() && count <= offer.item().getMaxStackSize()
                    && BuiltInRegistries.ITEM.getKey(offer.item().getItem()).toString().equals(item);
        }

        boolean beats(Bid old) {
            return old == null || offer.price() < old.offer.price()
                    || offer.price() == old.offer.price() && farmer.compareTo(old.farmer) < 0;
        }
    }

    private static Bid select(ServerPlayer buyer, CourierAccess.Binding b, String item, int count, long ceiling) {
        var level = buyer.serverLevel();
        var town = SettlementRoster.get(level).town(b.town());
        Bid best = null;
        for (var person : town.settlers()) {
            var farmer = person.npc();
            if (town.independent(farmer) == null) continue;
            var seller = level.getEntity(farmer);
            if (seller == null || buyer.distanceToSqr(seller) > 36
                    || buyer.distanceToSqr(Vec3.atCenterOf(BlockPos.of(person.work()))) > 36) continue;
            try {
                for (var offer:FreeFarmCounter.offers(buyer,farmer)) {
                    var bid=new Bid(farmer,offer);
                    if (bid.matches(item,count,ceiling) && bid.beats(best)) best=bid;
                }
            } catch (IllegalStateException | IllegalArgumentException unavailable) {
                continue;
            }
        }
        if (best == null) throw new IllegalArgumentException("Рядом нет доступной партии по указанной цене");
        return best;
    }

    public static CourierJob.View request(ServerPlayer buyer, BlockPos core, UUID order, UUID worker,
                                          BlockPos receiver, String item, int count, long maxUnitSpur) {
        if (!valid(item) || count < 1 || count > 99 || maxUnitSpur < 1 || maxUnitSpur > 100_000_000L)
            throw new IllegalArgumentException("Проверьте товар, количество и предел цены за единицу");
        var level = buyer.serverLevel();
        var book = CourierJob.book(level);
        return book.supply(buyer.getUUID(), core, order, worker, receiver, count, item, maxUnitSpur, () -> {
            var a = CourierAccess.resolve(level, buyer, core, worker, receiver);
            if (a == null || a.binding().form() != SettlementResidency.Form.PRIVATE
                    || buyer.distanceToSqr(Vec3.atCenterOf(a.binding().source())) > 36)
                throw new IllegalArgumentException("Проверьте близость к складу, права и частный договор кладовщика");
            var bid = select(buyer, a.binding(), item, count, maxUnitSpur);
            var p = new Purchase(bid.farmer(), bid.offer().lot(), item, bid.offer().price(), maxUnitSpur);
            var source = new Port(a.source());
            var target = new Port(a.receiver());
            var guard = SettlementData.path(level, "frontier_courier").resolveSibling("frontier_supply").resolve(order + ".once");
            var goods = bid.offer().item().copyWithCount(count);
            var view = book.reserve(order, a.binding(), count, source, target, p, () -> transfer(guard, order,
                    buyer.getUUID(), p, goods, buyer.getInventory(), source, target, level.registryAccess(),
                    () -> FreeFarmCounter.buy(buyer, p.farmer(), p.lot(), count, order), () -> {
                        var current = CourierAccess.resolve(level, buyer, core, worker, receiver);
                        return current != null && a.equals(current)
                                && buyer.distanceToSqr(Vec3.atCenterOf(a.binding().source())) <= 36;
                    }));
            TerritoryGuard.storage(buyer,a.binding().town(),receiver,true);
            buyer.containerMenu.broadcastChanges();
            return view;
        });
    }

    // F2 commits to its own forced journal before L1's next world save. An interrupted sale must
    // never permit a second debit against a different farmer with the same order ID.
    private static void claim(Path path, UUID buyer, Purchase p, int count) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, buyer + " " + count + " " + p.write(), StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        } catch (IOException e) {
            throw new IllegalStateException("Нет новой квитанции снабжения. Проверьте прежний заказ и журнал", e);
        }
    }

    static void transfer(Path guard, UUID order, UUID buyer, Purchase p, ItemStack goods, Container inventory,
                         Port source, Port target, HolderLookup.Provider lookup, Supplier<FarmMarket.Result> pay,
                         java.util.function.BooleanSupplier authorized) {
        int count = goods.getCount();
        if (inventory.getContainerSize() < 36 || goods.isEmpty() || order.equals(p.lot())
                || !BuiltInRegistries.ITEM.getKey(goods.getItem()).toString().equals(p.item()))
            throw new IllegalArgumentException("Проверьте партию и номер заказа");
        if (!room(goods, source, target, lookup)) throw new IllegalStateException("Освободите первый слот и место на приёмке");
        for (int i = 0; i < 36; i++)
            if (inventory.getItem(i).is(goods.getItem()))
                throw new IllegalArgumentException("Уберите такой же товар из инвентаря перед покупкой");
        var expected = goods.save(lookup);
        claim(guard, buyer, p, count);
        var result = pay.get();
        if (!"OK".equals(result.status())) {
            if ("HELD".equals(result.status()) || "REPLAY".equals(result.status()))
                throw new IllegalStateException("Платёж требует сверки. Повторное списание остановлено");
            try {
                Files.delete(guard);
            } catch (IOException e) {
                throw new IllegalStateException("Покупка отклонена. Проверьте квитанцию снабжения", e);
            }
            throw new IllegalArgumentException(switch (result.status()) {
                case "NO_CHANGE" -> "Недостаточно денег или нет сдачи";
                case "NO_SPACE" -> "Недостаточно места для покупки";
                default -> "Не удалось согласовать покупку";
            });
        }
        var receipt = result.receipt();
        if (receipt == null || !order.equals(receipt.id()) || receipt.action() != FarmMarket.Action.BUY
                || !buyer.equals(receipt.player()) || !p.farmer().equals(receipt.farmer()) || !p.lot().equals(receipt.link())
                || receipt.count() != count || receipt.spur() != Math.multiplyExact(p.unit(), count)
                || !authorized.getAsBoolean() || !room(goods, source, target, lookup))
            throw new IllegalStateException("Проверьте оплаченный товар в инвентаре и доступ к складу");
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            var held = inventory.getItem(i);
            if (!held.is(goods.getItem())) continue;
            if (slot != -1 || !expected.equals(held.save(lookup)))
                throw new IllegalStateException("Состав покупки изменился, товар оставлен у покупателя");
            slot = i;
        }
        if (slot < 0) throw new IllegalStateException("Покупка не найдена у покупателя, требуется сверка");
        var actual = inventory.removeItem(slot, count);
        inventory.setChanged();
        if (actual.isEmpty() || !inventory.getItem(slot).isEmpty() || !expected.equals(actual.save(lookup)))
            throw new IllegalStateException("Проверьте выдачу из инвентаря");
        source.items().setItem(0, actual);
        source.items().setChanged();
        if (!expected.equals(source.items().getItem(0).saveOptional(lookup)))
            throw new IllegalStateException("Проверьте поступление на склад");
    }

    private static boolean room(ItemStack goods, Port source, Port target, HolderLookup.Provider lookup) {
        return source.items().getItem(0).isEmpty() && CourierOrder.space(source.items(), true, goods, lookup) == 0
                && CourierOrder.space(target.items(), false, goods, lookup) >= 0;
    }
}
