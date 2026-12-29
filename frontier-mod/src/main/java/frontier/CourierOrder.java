package frontier;

import java.lang.ref.WeakReference;
import java.util.UUID;
import frontier.CourierAccess.Binding;
import frontier.CourierJob.Phase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/** A reservation is a comparison key only. Only removeItem can create cargo. */
final class CourierOrder {
    static final String KEY = "FrontierCourier";
    /** One named warehouse bin and one line of the builder's accepted estimate. */
    record Supply(UUID build,UUID builder,UUID vacancy,UUID seal,int slot,boolean valve,String material) {
        Supply(UUID build,UUID builder,UUID vacancy,UUID seal,int slot,boolean valve) {
            this(build,builder,vacancy,seal,slot,valve,null);
        }
        String proofKey() { return material==null?"FrontierIrrigationBuild":HomeBuild.STAMP; }
        Supply {
            if (build==null || builder==null || vacancy==null || seal==null || builder.equals(LandBook.NONE)
                    || vacancy.equals(LandBook.NONE) || seal.equals(LandBook.NONE) || slot<0 || slot>=18
                    || material!=null && (valve || !HomeSupply.allowed(material)))
                throw new IllegalArgumentException("Проверьте строителя, метку и ячейку склада");
        }
        void check(Binding binding,int count) {
            if (build.equals(LandBook.NONE) || binding.form()!=SettlementResidency.Form.MUNICIPAL
                    || builder.equals(binding.worker()) || vacancy.equals(binding.job()) || count<1
                    || count>(material!=null?64:valve?1:IrrigationOrder.MAX_PIPES))
                throw new IllegalArgumentException("Проверьте поручение на монтаж и партию деталей");
        }
        boolean accepts(ItemStack stack) {
            if (material!=null) return HomeSupply.plain(stack,material);
            return !stack.isEmpty() && stack.getComponentsPatch().isEmpty()
                    && stack.is(valve?Frontier.VALVE_ITEM.get():Frontier.PIPE_ITEM.get());
        }
        boolean stamped(CompoundTag source,CompoundTag receiver,Binding b) {
            if (!source.hasUUID(WarehouseSupply.KEY) || !seal.equals(source.getUUID(WarehouseSupply.KEY))) return false;
            if (build.equals(LandBook.NONE)) return true; // Estimate only, rejected by check before reservation.
            var proof=receiver.getCompound(proofKey());
            return proof.hasUUID("Order") && build.equals(proof.getUUID("Order"))
                    && proof.hasUUID("Worker") && builder.equals(proof.getUUID("Worker"))
                    && proof.hasUUID("Job") && vacancy.equals(proof.getUUID("Job"))
                    && proof.hasUUID("Town") && b.town().equals(proof.getUUID("Town"))
                    && proof.hasUUID("Owner") && b.owner().equals(proof.getUUID("Owner"))
                    && proof.contains("Core",Tag.TAG_LONG) && proof.getLong("Core")==b.core().asLong()
                    && proof.contains("Chest",Tag.TAG_LONG) && proof.getLong("Chest")==b.receiver().asLong()
                    && proof.contains("Installing",Tag.TAG_BYTE) && !proof.getBoolean("Installing");
        }
        CompoundTag write() {
            var n=new CompoundTag();
            n.putUUID("Build",build);
            n.putUUID("Builder",builder);
            n.putUUID("Vacancy",vacancy);
            n.putUUID("Seal",seal);
            n.putInt("Slot",slot);
            n.putBoolean("Valve",valve);
            if (material!=null) n.putString("Material",material);
            return n;
        }
        static Supply read(CompoundTag n) {
            return new Supply(n.getUUID("Build"),n.getUUID("Builder"),n.getUUID("Vacancy"),n.getUUID("Seal"),
                    n.getInt("Slot"),n.getBoolean("Valve"),n.contains("Material")?n.getString("Material"):null);
        }
    }

    record Port(Container items, CompoundTag data) {
        Port(ChestBlockEntity chest) { this(chest, chest.getPersistentData()); }
        void mark(UUID id, String step) { mark(id,step,null); }
        void mark(UUID id,String step,CompoundTag receipt) {
            var n = new CompoundTag();
            if (receipt!=null) n.put("Irrigation",receipt);
            n.putUUID("Order", id);
            n.putString("Step", step);
            data.put(KEY, n);
            items.setChanged();
        }
        boolean matches(UUID id, String step) {
            var n = data.getCompound(KEY);
            return n.hasUUID("Order") && id.equals(n.getUUID("Order")) && step.equals(n.getString("Step"));
        }
    }

    // A copied stamp cannot substitute for a different object within a still-loaded chunk.
    private static final class Witness {
        private WeakReference<LevelChunk> chunk;
        private WeakReference<Container> chest;
        boolean matches(Port port) {
            if (!(port.items instanceof ChestBlockEntity be)) return false;
            var pos = be.getBlockPos();
            var level = be.getLevel();
            LevelChunk current = null;
            if (level instanceof net.minecraft.server.level.ServerLevel server) {
                current = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (current == null) return false;
            }
            if (chunk != null && chunk.get() == current) return chest.get() == be;
            chunk = new WeakReference<>(current);
            chest = new WeakReference<>(be);
            return true;
        }
    }

    private final Witness from = new Witness(), to = new Witness();
    // This witness exists only between a verified physical pickup and the first write.
    // It is deliberately lost on reload: the receiver's file may then be ahead of the order.
    private WeakReference<Container> pickupSource;
    boolean canReturnDirectly() {
        return phase==Phase.RETURNING && freight==null && purchase==null && supply==null && !cargo.isEmpty()
                && b.form()==SettlementResidency.Form.MUNICIPAL && pickupSource!=null && pickupSource.get()!=null;
    }
    boolean sameChests(Port source, Port receiver) {
        return from.matches(source) && to.matches(receiver);
    }

    final UUID id;
    final Binding b;
    final int count;
    SupplyOrder.Purchase purchase;
    Supply supply;
    FreightOrder freight;
    private Tag reserved;
    private ItemStack cargo = ItemStack.EMPTY;
    private Phase phase;
    // The original TFC date survives sanitization and remains on the closed receipt.
    private long packedDate = CourierFood.NONE;
    private boolean returnedRotten;
    private boolean homeLoss;
    boolean homeLoss() { return homeLoss; }
    private CompoundTag pantry;

    // A closed ordinary delivery needs no receipt. Only fresh municipal produce is eligible for handoff.
    private void delivered(Port receiver,int slot,Tag after) {
        receiver.mark(id,"Delivered");
        if (b.form()!=SettlementResidency.Form.MUNICIPAL || packedDate<0 || !(after instanceof CompoundTag image)) return;
        pantry=KitchenLot.proof(receiver,slot,count,packedDate,image);
        if (pantry!=null) {
            receiver.data().getCompound(KEY).put(KitchenLot.KEY,pantry.copy());
            receiver.items().setChanged();
        }
    }

    KitchenLot lot(Port receiver) {
        if (phase!=Phase.DONE || pantry==null || !receiver.matches(id,"Delivered")
                || !(receiver.items() instanceof ChestBlockEntity chest) || !b.receiver().equals(chest.getBlockPos()))
            throw new IllegalStateException("Нет новой поставки овощей для приёмки");
        var result=KitchenLot.check(receiver,pantry,count,packedDate);
        if (!to.matches(receiver)) throw new IllegalStateException("Сундук кладовой изменился");
        return result;
    }

    void claim(Port receiver,KitchenLot expected) {
        if (!expected.equals(lot(receiver))) throw new IllegalStateException("Партия изменилась");
        pantry=null;
        receiver.mark(id,"Receiving");
    }
    String reason = "";
    final CourierWalk walk = new CourierWalk();

    CourierOrder(UUID id, Binding b, int count) {
        if (count < 1 || count > 99) throw new IllegalArgumentException("Недопустимое количество");
        this.id = id;
        this.b = b;
        this.count = count;
        phase = Phase.RESERVED;
    }

    Phase phase() { return phase; }
    boolean pending() { return phase != Phase.DONE && phase != Phase.CANCELLED; }
    boolean moving() { return pending() && phase != Phase.HELD; }
    // A loaded cart stays in the keeper's care through the meal break. No new trip starts then.
    boolean onDuty(ResidentRoutinePolicy.Activity activity) {
        return moving() && (activity == ResidentRoutinePolicy.Activity.WORK
                || activity == ResidentRoutinePolicy.Activity.FOOD && freight != null
                && (phase == Phase.CARRYING || phase == Phase.RETURNING));
    }
    BlockPos target() { return phase == Phase.CARRYING ? b.receiver() : b.source(); }

    CourierJob.View view(UUID actor) {
        if (!b.owner().equals(actor)) throw new IllegalArgumentException("Заказ недоступен");
        String message = homeLoss ? "Груз стройки списан без возврата" : reason;
        if (returnedRotten) message = "Испорченная партия возвращена на исходный склад. " + message;
        if (packedDate >= 0) message += " · дата TFC " + packedDate;
        return new CourierJob.View(id, b.worker(), b.source(), b.receiver(), count, phase, cargo.copy(), message);
    }

    // A lost destination is never a receipt. Only the detached, still identifiable home load may be discarded.
    boolean canWriteOffHome(Port source) {
        return (phase==Phase.CARRYING || phase==Phase.RETURNING) && !homeLoss && reserved==null
                && freight==null && purchase==null && supply!=null && supply.material()!=null
                && b.form()==SettlementResidency.Form.MUNICIPAL && b.owner().equals(b.founder())
                && cargo.getCount()==count && supply.accepts(cargo)
                && source.items() instanceof ChestBlockEntity bin && !bin.isRemoved() && b.source().equals(bin.getBlockPos())
                && source.data().hasUUID(WarehouseSupply.KEY) && supply.seal().equals(source.data().getUUID(WarehouseSupply.KEY))
                && source.matches(id,"Taken") && receipt().equals(source.data().getCompound(KEY).get("Irrigation"))
                && from.matches(source);
    }

    void writeOffHome(Port source) {
        if (!canWriteOffHome(source)) throw new IllegalStateException("Сверьте выдачу материалов со склада");
        cargo=ItemStack.EMPTY;
        pickupSource=null;
        homeLoss=true;
        phase=Phase.CANCELLED;
        reason="";
    }

    void cancel() {
        if (phase == Phase.HELD || phase == Phase.DONE) throw new IllegalStateException("Отмена недоступна");
        if (phase == Phase.RESERVED) {
            reserved = null;
            phase = Phase.CANCELLED;
        } else if (phase == Phase.CARRYING) phase = Phase.RETURNING;
        reason = "";
    }

    private int sourceSlot() { return supply==null ? 0 : supply.slot(); }

    void reserve(Port source, HolderLookup.Provider lookup) {
        if (supply!=null) {
            supply.check(b,count);
            if (sourceSlot()>=source.items.getContainerSize() || !supply.accepts(source.items.getItem(sourceSlot())))
                throw new IllegalArgumentException("В ячейке нет нужных деталей для монтажа");
        }
        var stack = source.items.getItem(sourceSlot());
        if (stack.isEmpty() || stack.getCount() < count || stack.getCount() > stack.getMaxStackSize())
            throw new IllegalArgumentException(supply==null?"В первом слоте недостаточно товара":"Не хватает деталей в выбранной ячейке");
        reserved = stack.copyWithCount(count).save(lookup);
    }

    // Bind both open stamps to the exact bin, worker and quantity across a normal reload.
    CompoundTag receipt() {
        if (supply==null) return null;
        var tag=supply.write();
        tag.putUUID("Keeper",b.worker());
        tag.putUUID("KeeperJob",b.job());
        tag.putLong("Source",b.source().asLong());
        tag.putInt("Count",count);
        return tag;
    }

    boolean authorized(Port source,Port receiver) {
        if (supply==null) return true;
        if (!supply.stamped(source.data,receiver.data,b)) return false;
        var proof=receiver.data.getCompound(supply.proofKey());
        if (!proof.contains("Shipped",Tag.TAG_INT)) return false;
        int i=proof.getInt("Shipped");
        try {
            if (supply.material()!=null)
                return HomeSupply.read(proof.getCompound("Supply")).authorized(this,i,source.items);
            var plan=IrrigationSupply.read(proof.getCompound("Supply"));
            if (i<0 || i>=plan.trips().size() || !plan.order(supply.build(),i).equals(id)) return false;
            var trip=plan.trips().get(i);
            return trip.keeper().equals(b.worker()) && trip.job().equals(b.job()) && trip.from().equals(b.source())
                    && trip.slot()==supply.slot() && trip.seal().equals(supply.seal()) && trip.valve()==supply.valve()
                    && trip.count()==count && trip.slot()<source.items.getContainerSize()
                    && (phase!=Phase.RESERVED || source.items.getItem(trip.slot()).getCount()==trip.stock());
        } catch (IllegalArgumentException|IllegalStateException badReceipt) { return false; }
    }

    boolean confirmed(Port source, Port receiver) {
        if (receiver==null) return canReturnDirectly() && pickupSource.get()==source.items
                && source.matches(id,"Taken") && from.matches(source);
        var receipt=receipt();
        return java.util.Objects.equals(receipt,source.data.getCompound(KEY).get("Irrigation"))
                && java.util.Objects.equals(receipt,receiver.data.getCompound(KEY).get("Irrigation"))
                && authorized(source,receiver)
                && source.matches(id, phase == Phase.RESERVED ? "Reserved" : "Taken") && receiver.matches(id, "Open")
                && sameChests(source, receiver);
    }

    private boolean enough(ItemStack stack, HolderLookup.Provider lookup) {
        return !stack.isEmpty() && stack.getCount() >= count && stack.getCount() <= stack.getMaxStackSize()
                && reserved.equals(stack.copyWithCount(count).save(lookup));
    }

    private boolean edible(ItemStack stack) {
        var food = CourierFood.inspect(stack, packedDate);
        if (food == CourierFood.State.UNKNOWN || CourierFood.sealed(stack)) {
            reason = "Проверьте пломбу, состав и дату TFC";
            return false;
        }
        if (food == CourierFood.State.SPOILED && phase != Phase.RETURNING) {
            reason = "Партия испортилась. " + (phase == Phase.RESERVED ? "Отмените бронь" : "Верните груз")
                    + " · /frontier-courier cancel " + id;
            return false;
        }
        return true;
    }

    /** Preview what can actually enter a chest. The physical stack stays sealed until removal. */
    private ItemStack unpack(ItemStack actual, HolderLookup.Provider lookup) {
        if (actual.isEmpty()) return ItemStack.EMPTY;
        var plain = actual.copy();
        if (packedDate >= 0 && !CourierFood.unseal(plain, id, packedDate, reserved)) return ItemStack.EMPTY;
        var image = plain.save(lookup);
        if (!reserved.equals(image) && !(packedDate >= 0 && CourierFood.sameAfterDecay(reserved, image)
                && CourierFood.inspect(plain, packedDate) == CourierFood.State.SPOILED)) return ItemStack.EMPTY;
        return plain;
    }

    /** The sealed bill of lading is a comparison key, never a source of deliverable items. */
    boolean freightReady(Port source, Port receiver, Container cart, HolderLookup.Provider lookup) {
        if (freight == null || !moving() || !confirmed(source, receiver)) {
            reason = "Проверьте бронь складов";
            return false;
        }
        if (phase == Phase.RESERVED) {
            if (!cart.isEmpty()) {
                reason = "Освободите грузовую повозку";
                return false;
            }
            if (!ready(source, receiver, lookup)) return false;
            var offered = source.items.getItem(0).copyWithCount(count);
            if (space(cart, true, offered, lookup) < 0) {
                reason = "Нет места для всей партии";
                return false;
            }
            return true;
        }
        var actual = unpack(cart.getItem(0), lookup);
        if (actual.isEmpty()) {
            boolean legacy = packedDate < 0 && CourierFood.date(reserved) >= 0 && !cart.getItem(0).isEmpty()
                    && CourierFood.sameAfterDecay(reserved, cart.getItem(0).save(lookup))
                    && CourierFood.inspect(cart.getItem(0), CourierFood.date(reserved)) == CourierFood.State.SPOILED;
            reason = legacy ? "Партия испортилась до сверки. Груз прежнего рейса без пломбы требует ручной проверки"
                    : "Состав партии или пломба изменены. Требуется сверка груза";
            return false;
        }
        if (!edible(actual)) return false;
        for (int i=1; i<cart.getContainerSize(); i++) {
            if (!cart.getItem(i).isEmpty()) {
                reason = "Уберите посторонний груз";
                return false;
            }
        }
        boolean back = phase == Phase.RETURNING;
        if (space(back ? source.items : receiver.items, back, actual, lookup) >= 0) return true;
        reason = back ? "Нет места для возврата. Освободите слот 0" : "Нет места для всей партии";
        return false;
    }

    void transferFreight(Port source, Port receiver, Container cart, HolderLookup.Provider lookup) {
        if (!freightReady(source, receiver, cart, lookup)) return;
        boolean load = phase == Phase.RESERVED;
        boolean back = phase == Phase.RETURNING;
        var origin = load ? source.items : cart;
        var dest = load ? cart : back ? source.items : receiver.items;
        var plain = load ? ItemStack.EMPTY : unpack(cart.getItem(0), lookup);
        if (!load && plain.isEmpty()) return;
        int slot = load ? 0 : space(dest, back, plain, lookup);
        if (slot < 0) return;
        int remainder = origin.getItem(0).getCount() - count;
        int total = dest.getItem(slot).getCount() + count;
        phase = Phase.HELD;
        reason = "Требуется сверка перегрузки";
        // Never reconstruct the shipment from the manifest, including after reload.
        var moved = origin.removeItem(0, count);
        origin.setChanged();
        if (moved.isEmpty() || origin.getItem(0).getCount() != remainder
                || remainder > 0 && !enoughRemainder(origin.getItem(0), lookup)) return;
        if (load) {
            if (!reserved.equals(moved.save(lookup))) return;
            packedDate = CourierFood.date(reserved);
            if (packedDate >= 0) CourierFood.seal(moved, id, packedDate);
        } else {
            if (packedDate >= 0 && !CourierFood.unseal(moved, id, packedDate, reserved)) return;
            if (!plain.save(lookup).equals(moved.save(lookup))) return;
        }
        moved.setCount(total);
        var expected = moved.save(lookup);
        dest.setItem(slot, moved);
        dest.setChanged();
        if (!expected.equals(dest.getItem(slot).saveOptional(lookup))) return;
        if (load) {
            source.mark(id, "Taken");
            phase = Phase.CARRYING;
        } else {
            returnedRotten = back && CourierFood.date(expected) == CourierFood.ROTTEN;
            if (back) source.mark(id,"Returned");
            else delivered(receiver,slot,expected);
            reserved = null;
            phase = back ? Phase.CANCELLED : Phase.DONE;
        }
        reason = "";
    }

    private boolean enoughRemainder(ItemStack stack, HolderLookup.Provider lookup) {
        return !stack.isEmpty() && reserved.equals(stack.copyWithCount(count).save(lookup));
    }

    // Keep an actionable reason visible until replenishment or a slot is actually available.
    boolean ready(Port source, Port receiver, HolderLookup.Provider lookup) {
        if (phase == Phase.RESERVED) {
            var offered = source.items.getItem(sourceSlot());
            if (supply!=null && !supply.accepts(offered)) {
                reason="Проверьте детали в ячейке "+(sourceSlot()+1);
                return false;
            }
            if (!offered.isEmpty() && !edible(offered)) return false;
            if (supply!=null && enough(offered,lookup) && supplySpace(receiver.items,offered.copyWithCount(count),lookup)<0) {
                reason="Освободите место в рабочем сундуке начиная с 3-й ячейки";
                return false;
            }
            if (receiver.data.contains(WarehouseSupply.KEY) && enough(offered,lookup)
                    && space(receiver.items,false,offered.copyWithCount(count),lookup)<0) {
                reason="Нет места для партии в сундуке TFC";
                return false;
            }
            if (enough(offered, lookup)) return true;
            reason = "Не хватает товара или изменились компоненты";
        } else {
            if (!edible(cargo)) return false;
            boolean back = phase == Phase.RETURNING;
            if (space(back ? source.items : receiver.items, back, lookup) >= 0) return true;
            reason = back ? "Нет места для возврата. Освободите слот "+sourceSlot() : "Нет места для всей партии";
        }
        return false;
    }

    /** At most one container mutation per visit. Never retry a write with an uncertain result. */
    void arrive(Port source, Port receiver, HolderLookup.Provider lookup) {
        if (!moving() || freight != null) return;
        if (!confirmed(source, receiver)) {
            reason = "Метка склада изменилась";
            return;
        }
        if (!ready(source, receiver, lookup)) return;
        if (phase == Phase.RESERVED) {
            var stack = source.items.getItem(sourceSlot());
            int left = stack.getCount() - count;
            phase = Phase.HELD;
            reason = "Требуется сверка выдачи";
            cargo = source.items.removeItem(sourceSlot(), count);
            var after = source.items.getItem(sourceSlot());
            if (cargo.isEmpty() || !reserved.equals(cargo.save(lookup)) || after.getCount() != left
                    || left > 0 && !reserved.equals(after.copyWithCount(count).save(lookup))) return;
            source.mark(id,"Taken",receipt());
            packedDate = CourierFood.date(reserved);
            reserved = null;
            pickupSource=new WeakReference<>(source.items);
            phase = Phase.CARRYING;
        } else {
            boolean back = phase == Phase.RETURNING;
            var dest = back ? source : receiver;
            int slot = space(dest.items, back, lookup);
            if (slot < 0) {
                reason = back ? "Нет места для возврата. Освободите слот "+sourceSlot() : "Нет места для всей партии";
                return;
            }
            int total = dest.items.getItem(slot).getCount() + count;
            ItemStack merged = cargo.copyWithCount(total);
            Tag expected = merged.save(lookup);
            phase = Phase.HELD;
            pickupSource=null;
            reason = "Требуется сверка приёмки";
            try {
                dest.items.setItem(slot, merged);
            } finally {
                var actual = dest.items.getItem(slot);
                if (!actual.isEmpty() && expected.equals(actual.save(lookup))) cargo = ItemStack.EMPTY;
            }
            if (!cargo.isEmpty()) return;
            returnedRotten = back && CourierFood.date(expected) == CourierFood.ROTTEN;
            if (back) dest.mark(id,"Returned");
            else delivered(dest,slot,expected);
            phase = back ? Phase.CANCELLED : Phase.DONE;
        }
        reason = "";
    }

    private int space(Container dest, boolean back, HolderLookup.Provider lookup) {
        if (supply!=null) return back?space(dest,sourceSlot(),sourceSlot()+1,cargo,lookup):supplySpace(dest,cargo,lookup);
        return space(dest, back, cargo, lookup);
    }

    static int supplySpace(Container dest,ItemStack cargo,HolderLookup.Provider lookup) {
        return cargo.isEmpty()?-1:space(dest,2,dest.getContainerSize(),cargo,lookup);
    }

    static int space(Container dest, boolean back, ItemStack cargo, HolderLookup.Provider lookup) {
        // Two rotten stacks both carry -4. Merging them would lose the boundary of the returned lot.
        if (back && !dest.getItem(0).isEmpty() && CourierFood.date(cargo.saveOptional(lookup)) == CourierFood.ROTTEN)
            return -1;
        return space(dest,0,back?1:dest.getContainerSize(),cargo,lookup);
    }

    private static int space(Container dest,int first,int end,ItemStack cargo,HolderLookup.Provider lookup) {
        int count=cargo.getCount();
        if (end>dest.getContainerSize()) return -1;
        for (int i=first;i<end;i++) {
            var stack = dest.getItem(i);
            if (stack.getCount() + count > dest.getMaxStackSize(cargo)
                    || !dest.canPlaceItem(i, cargo)) continue;
            if (stack.isEmpty() || ItemStack.isSameItemSameComponents(stack, cargo)
                    && stack.copyWithCount(count).save(lookup).equals(cargo.save(lookup))) return i;
        }
        return -1;
    }

    CompoundTag write(HolderLookup.Provider lookup) {
        var n = new CompoundTag();
        n.putUUID("Order", id);
        n.putUUID("Town", b.town());
        n.putUUID("Founder", b.founder());
        n.putLong("Core", b.core().asLong());
        n.putUUID("Owner", b.owner());
        n.putUUID("Worker", b.worker());
        n.putString("Form", b.form().name());
        n.putUUID("Job", b.job());
        n.putLong("Source", b.source().asLong());
        n.putLong("Receiver", b.receiver().asLong());
        n.putInt("Count", count);
        n.putString("Phase", phase.name());
        if (packedDate >= 0) n.putLong("PackedDate", packedDate);
        if (homeLoss) n.putBoolean("HomeLoss",true);
        if (returnedRotten) n.putBoolean("ReturnedRotten", true);
        if (pantry!=null) n.put(KitchenLot.KEY,pantry.copy());
        if (purchase != null) n.put("Supply", purchase.write());
        if (supply!=null) n.put("Irrigation",supply.write());
        if (freight != null) n.put("Freight", freight.write());
        if (reserved != null) n.put(freight != null && phase != Phase.RESERVED ? "Manifest" : "Reserved", reserved.copy());
        if (!cargo.isEmpty()) n.put("Cargo", cargo.save(lookup));
        return n;
    }

    static CourierOrder read(CompoundTag n, HolderLookup.Provider lookup) {
        for (String key : new String[]{"Order","Town","Founder","Owner","Worker","Job"})
            if (!n.hasUUID(key)) throw new IllegalArgumentException("missing courier UUID " + key);
        var b = new Binding(n.getUUID("Town"), n.getUUID("Founder"), BlockPos.of(n.getLong("Core")),
                n.getUUID("Owner"), n.getUUID("Worker"), SettlementResidency.Form.valueOf(n.getString("Form")),
                n.getUUID("Job"), BlockPos.of(n.getLong("Source")), BlockPos.of(n.getLong("Receiver")));
        var o = new CourierOrder(n.getUUID("Order"), b, n.getInt("Count"));
        o.phase = Phase.valueOf(n.getString("Phase"));
        if (n.contains("PackedDate")) o.packedDate = n.getLong("PackedDate");
        o.returnedRotten = n.getBoolean("ReturnedRotten");
        if (o.returnedRotten && o.phase != Phase.CANCELLED || o.packedDate >= 0 && o.phase == Phase.RESERVED)
            throw new IllegalArgumentException("unexpected food receipt");
        if (n.contains(KitchenLot.KEY)) {
            if (o.phase!=Phase.DONE || b.form()!=SettlementResidency.Form.MUNICIPAL
                    || !KitchenLot.valid(n.getCompound(KitchenLot.KEY),o.count,o.packedDate))
                throw new IllegalArgumentException("invalid pantry receipt");
            o.pantry=n.getCompound(KitchenLot.KEY).copy();
        }
        if (n.contains("Supply")) {
            o.purchase = SupplyOrder.Purchase.read(n.getCompound("Supply"));
            if (b.form() != SettlementResidency.Form.PRIVATE || o.purchase.farmer().equals(b.worker()))
                throw new IllegalArgumentException("invalid supplier");
        }
        if (n.contains("Freight")) o.freight = FreightOrder.read(n.getCompound("Freight"), b);
        if (n.contains("Irrigation")) {
            o.supply=Supply.read(n.getCompound("Irrigation"));
            o.supply.check(b,o.count);
            if (o.freight!=null || o.purchase!=null || o.pantry!=null || o.packedDate!=CourierFood.NONE || o.returnedRotten)
                throw new IllegalArgumentException("invalid irrigation delivery");
        }
        if (n.contains("HomeLoss")) {
            if (o.phase!=Phase.CANCELLED || o.supply==null || o.supply.material()==null
                    || !o.b.owner().equals(o.b.founder()) || !n.getBoolean("HomeLoss"))
                throw new IllegalArgumentException("invalid home loss");
            o.homeLoss=true;
        }
        String proof = o.freight != null && o.phase != Phase.RESERVED ? "Manifest" : "Reserved";
        if (n.contains(proof)) {
            o.reserved = n.get(proof).copy();
            var stack = ItemStack.parse(lookup, o.reserved).orElseThrow();
            if (stack.getCount() != o.count || stack.getMaxStackSize() < o.count
                    || o.supply!=null && !o.supply.accepts(stack)
                    || !CourierFood.validImage(o.reserved, stack, lookup)
                    || o.packedDate >= 0 && CourierFood.date(o.reserved) != o.packedDate)
                throw new IllegalArgumentException("invalid reservation");
        }
        if (n.contains("Cargo")) {
            var saved = n.get("Cargo");
            o.cargo = ItemStack.parse(lookup, saved).orElseThrow();
            if (o.supply!=null && (!o.supply.accepts(o.cargo) || o.cargo.getCount()!=o.count)
                    || !CourierFood.validImage(saved, o.cargo, lookup)
                    || o.packedDate >= 0 && CourierFood.inspect(o.cargo, o.packedDate) == CourierFood.State.UNKNOWN)
                throw new IllegalArgumentException("invalid courier food");
            // Only a verified TFC transition may change the detached journal during load.
            n.put("Cargo", o.cargo.save(lookup));
        }
        if (o.freight != null && (!o.cargo.isEmpty() || o.pending() != (o.reserved != null)))
            throw new IllegalArgumentException("invalid freight");
        if (o.phase == Phase.HELD) o.reason = "Требуется сверка";
        else if (o.freight == null && ((o.phase == Phase.RESERVED) != (o.reserved != null)
                || (o.phase == Phase.CARRYING || o.phase == Phase.RETURNING) != !o.cargo.isEmpty()
                || !o.cargo.isEmpty() && (o.cargo.getCount() != o.count || o.cargo.getMaxStackSize() < o.count)))
            throw new IllegalArgumentException("invalid cargo state");
        if (o.purchase != null) {
            for (String key : new String[]{"Cargo", proof}) {
                if (n.contains(key) && !o.purchase.item().equals(n.getCompound(key).getString("id")))
                    throw new IllegalArgumentException("wrong supply item");
            }
        }
        if (!n.equals(o.write(lookup))) throw new IllegalArgumentException("invalid courier order");
        return o;
    }
}
