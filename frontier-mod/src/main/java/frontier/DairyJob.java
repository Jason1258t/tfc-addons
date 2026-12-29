package frontier;

import java.util.UUID;
import frontier.DairyAccess.Binding;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** One explicit, single-portion order per dimension. Cargo belongs to the order even when the NPC is absent. */
public final class DairyJob extends SettlementData {
    public enum Phase { FREE, PICKUP, MILK, POUR, RETURN, DONE, HELD }
    private static final String ORDER = "FrontierDairyOrder", STEP = "FrontierDairyStep";
    private final HolderLookup.Provider lookup;
    private Binding binding;
    private Phase phase = Phase.FREE;
    private ItemStack cargo = ItemStack.EMPTY;
    // A modded event may put output outside the active hand. Retain the whole remainder for manual review.
    private ListTag heldInventory = new ListTag();
    private boolean busy;
    // Identity of this single in-flight useItemOn. A copied profile or another FakePlayer cannot deposit.
    private net.minecraft.server.level.ServerPlayer pouring;
    static boolean canFillVat(ServerLevel level,net.minecraft.server.level.ServerPlayer actor,BlockPos pos) {
        if (actor==null || !level.getServer().isSameThread()) return false;
        var job=get(level);
        return !job.quarantined() && job.busy && job.phase==Phase.HELD && job.pen!=null && job.pouring==actor
                && job.binding!=null && job.binding.receiver().equals(pos) && actor.level()==level
                && DairyTfc.bucket(actor.getMainHandItem(),true,job.milk);
    }
    // Absent for the original explicit command and for jobs loaded from pre-pen saves.
    private UUID pen;
    private DairyDestination destination=DairyDestination.BARREL;
    private DairyTfc.Milk milk=DairyTfc.Milk.COW;
    private boolean recalled;
    private long started;
    // Detect a different block entity while this chunk stays live. Across loads use the chunk receipt.
    private java.lang.ref.WeakReference<net.minecraft.world.level.chunk.LevelChunk> seenChunk;
    private java.lang.ref.WeakReference<BlockEntity> seenBarrel;

    private boolean sameReceiver(ServerLevel level, BlockEntity barrel) {
        BlockPos pos = barrel.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return false;
        if (seenChunk != null && seenChunk.get() == chunk) {
            if (seenBarrel.get() == barrel) return true;
            change(Phase.HELD);
            return false;
        }
        seenChunk = new java.lang.ref.WeakReference<>(chunk);
        seenBarrel = new java.lang.ref.WeakReference<>(barrel);
        return true;
    }

    private DairyJob(HolderLookup.Provider lookup) { this.lookup = lookup; }
    public static DairyJob get(ServerLevel level) {
        return get(level, "frontier_dairy", () -> new DairyJob(level.registryAccess()), DairyJob::load);
    }
    public Phase phase() { return phase; }
    public ItemStack cargo() { return cargo.copy(); }
    public UUID worker() { return binding.worker(); }
    DairyTfc.Milk milk() {return milk;}
    public UUID animal() { return binding.animal(); }

    @Nullable Binding binding() { return binding; }

    static boolean occupied(ServerLevel level, BlockPos pos) {
        var job=get(level);
        return job.quarantined() || job.binding!=null && job.phase!=Phase.DONE && job.binding.receiver().equals(pos);
    }

    String status(SettlementService.Context c) {
        if (quarantined()) return "Нужна сверка сохранённого поручения";
        if (binding==null || phase==Phase.FREE) return "Можно назначить дойку";
        if (!binding.town().equals(c.town().id()) || !binding.owner().equals(c.actor().getUUID())
                || binding.core().asLong()!=c.town().core())
            return phase==Phase.DONE ? "Можно назначить дойку" : "Сейчас выполняется другая дойка";
        if (recalled && phase==Phase.DONE) return "Дойка отменена. Ведро в сундуке";
        if (phase==Phase.DONE) return milk.label+" · доставлено 1 000 мБ. Ведро возвращено";
        if (phase==Phase.HELD || busy) return "Нужна сверка груза и бочки. Повтор исключён";
        var l=c.level();
        if (!DairyAccess.permitted(l,binding)) return "Проверьте наём, жильё и оплату животновода";
        var a=DairyAccess.check(l,binding,c.actor(),needsCow(),recalled);
        if (a==null) return "Проверьте доступ к работнику, животному, сундуку и бочке";
        if (!matches(a.chest(), phase==Phase.PICKUP ? Phase.PICKUP : Phase.RETURN)
                || !recalled && !DairyReceipt.matches(l,a.barrel(),binding.order(),phase==Phase.RETURN,milk))
            return "Проверьте метку сундука и исходный объём бочки";
        if (phase!=Phase.RETURN && !DairyTfc.accepts(a.barrel(),milk))
            return "Откройте вертикальную бочку и освободите место для молока";
        if (phase==Phase.PICKUP || phase==Phase.MILK) {
            var reason=DairyTfc.condition(a.cow());
            if (!reason.isEmpty()) return reason;
        }
        var slot=a.chest().getItem(0);
        if (phase==Phase.PICKUP && !DairyTfc.bucket(slot,false,milk)) return "Положите пустое деревянное ведро в первую ячейку";
        if (phase!=Phase.PICKUP && !slot.isEmpty()) return "Освободите первую ячейку для возврата ведра";
        if (ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()!=ResidentRoutinePolicy.Activity.WORK)
            return "Продолжит в рабочее время";
        var observation=ResidentRoutineData.get(l).observation(worker());
        if (observation!=null && observation.state()==ResidentRoutinePolicy.State.UNREACHABLE)
            return "Проверьте проход к точке " + focus(a).toShortString();
        return switch (phase) {
            case PICKUP -> "Идёт за ведром";
            case MILK -> "Идёт к животному";
            case POUR -> "Несёт молоко к бочке";
            case RETURN -> "Возвращает пустое ведро";
            default -> "Проверьте поручение";
        };
    }

    void assignFromBook(SettlementService.Context c,UUID worker,UUID animal,BlockPos receiver) {
        var assigned=DairyPens.get(c.level()).receiver(receiver);
        var cow=c.level().getEntity(animal);
        if (assigned==null || !assigned.worker().equals(worker) || !assigned.permits(c,cow) || !DairyTfc.condition(cow).isEmpty()
                || !assigned.destination().equals(DairyDestination.at(c,receiver)) || !DairyAccess.permitted(c.level(),assigned.binding(animal)))
            throw new IllegalArgumentException("Проверьте загон животновода и рабочие точки");
        DairyAccess.station(c,assigned.work());
        assign(c,worker,animal,receiver,assigned);
    }

    public void assign(SettlementService.Context c, UUID worker, UUID animal, BlockPos receiver) {
        assign(c,worker,animal,receiver,null);
    }

    private void assign(SettlementService.Context c,UUID worker,UUID animal,BlockPos receiver,DairyPens.Pen assignment) {
        mutable();
        var level = c.level();
        if (!level.getServer().isSameThread() || this != get(level) || busy
                || phase != Phase.FREE && phase != Phase.DONE) throw new IllegalArgumentException("Поручение занято");
        if (CheeseJob.occupied(level,receiver)) throw new IllegalArgumentException("Бочка занята сыроваром");
        var town = c.town();
        var resident = town.resident(worker);
        if (resident == null) throw new IllegalArgumentException("Нет жителя");
        var vacancy = town.vacancy(resident.vacancy());
        if (vacancy == null) throw new IllegalArgumentException("Нет вакансии");
        var candidate = new Binding(UUID.randomUUID(), town.id(), town.owner(), BlockPos.of(town.core()),
                vacancy.id(), worker, BlockPos.of(vacancy.work()), animal, receiver.immutable());
        var access = DairyAccess.check(level, candidate, c.actor());
        var kind=access==null?null:DairyTfc.Milk.of(access.cow());
        if (kind==null || assignment==null && (kind!=DairyTfc.Milk.COW || access.barrel() instanceof MilkVat)
                || !DairyTfc.ready(access.cow()) || !DairyTfc.accepts(access.barrel(),kind)
                || !DairyTfc.bucket(access.chest().getItem(0), false,kind))
            throw new IllegalArgumentException("Проверьте доступ, животновода, животное, ведро и бочку");
        seenChunk = null;
        if (!sameReceiver(level, access.barrel())) throw new IllegalArgumentException("Чанк недоступен");
        binding = candidate;
        pen=assignment==null?null:assignment.id();
        destination=assignment==null?DairyDestination.BARREL:assignment.destination();
        milk=kind;
        recalled=false;
        started=level.getGameTime();
        mark(access.chest(), Phase.PICKUP);
        DairyReceipt.write(level, access.barrel(), binding.order(), false,milk);
        change(Phase.PICKUP);
    }

    private void mark(BlockEntity endpoint, Phase stage) {
        var tag = endpoint.getPersistentData();
        tag.putUUID(ORDER, binding.order());
        tag.putString(STEP, stage.name());
        endpoint.setChanged();
    }

    private boolean matches(BlockEntity endpoint, Phase stage) {
        var tag = endpoint.getPersistentData();
        return tag.hasUUID(ORDER) && binding.order().equals(tag.getUUID(ORDER)) && stage.name().equals(tag.getString(STEP));
    }

    private void change(Phase next) {
        phase = next;
        setDirty();
    }

    static @Nullable DairyJob active(ServerLevel level, UUID npc) {
        var job = get(level);
        return !job.quarantined() && job.binding != null && job.worker().equals(npc) && job.phase != Phase.DONE ? job : null;
    }

    private boolean needsCow() {
        return pen==null || phase==Phase.MILK || phase==Phase.PICKUP;
    }

    // Only recall a trip for which no milk was collected. The actual bucket travels home.
    private void recall() {
        recalled=true;
        change(phase==Phase.PICKUP?Phase.DONE:Phase.RETURN);
    }

    private @Nullable DairyAccess resolve(ServerLevel level) {
        if (busy || quarantined() || phase == Phase.HELD || phase == Phase.DONE || phase == Phase.FREE) return null;
        var owner = level.players().stream().filter(p -> binding.owner().equals(p.getUUID())).findFirst().orElse(null);
        if (pen!=null) {
            if (owner==null || !DairyAccess.permitted(level,binding)) return null;
            try {
                var c=SettlementService.context(owner,binding.core(),true);
                if (!c.town().id().equals(binding.town())) return null;
                DairyAccess.station(c,binding.work());
                if (needsCow()) {
                    var current=DairyPens.get(level).receiver(binding.receiver());
                    var cow=level.getEntity(animal());
                    if (current==null || current.milk()!=milk || !current.worker().equals(worker()) || !current.id().equals(pen) || !current.vacancy().equals(binding.vacancy())
                            || !current.work().equals(binding.work()) || !current.permits(c,cow)
                            || !DairyTfc.condition(cow).isEmpty() || level.getGameTime()-started>2400) {
                        recall();
                        return null;
                    }
                }
                if (!recalled && !destination.equals(DairyDestination.at(c,binding.receiver()))) {
                    if (needsCow()) recall();
                    return null;
                }
            } catch (IllegalArgumentException | IllegalStateException unavailable) {return null;}
        }
        var a = DairyAccess.check(level, binding, owner,needsCow(),recalled);
        if (a == null || !recalled && (CheeseJob.occupied(level,binding.receiver()) || !sameReceiver(level, a.barrel())) || !matches(a.chest(), phase == Phase.PICKUP ? Phase.PICKUP : Phase.RETURN)
                || !recalled && !DairyReceipt.matches(level, a.barrel(), binding.order(), phase == Phase.RETURN,milk)) return null;
        if (phase != Phase.RETURN && !DairyTfc.accepts(a.barrel(),milk)) return null;
        if (needsCow()) {
            var animalData = a.cow().getPersistentData();
            boolean milked = animalData.hasUUID(ORDER) && binding.order().equals(animalData.getUUID(ORDER));
            if (milked != (phase == Phase.POUR || phase == Phase.RETURN)) return null;
            if (!milked && !DairyTfc.ready(a.cow())) return null;
        }
        var slot = a.chest().getItem(0);
        if (phase == Phase.PICKUP ? !DairyTfc.bucket(slot, false,milk) : !slot.isEmpty()) return null;
        return phase == Phase.PICKUP || DairyTfc.bucket(cargo, phase == Phase.POUR,milk) ? a : null;
    }

    private BlockPos focus(DairyAccess access) {
        return switch (phase) {
            case MILK -> access.cow().blockPosition();
            case POUR -> binding.receiver();
            default -> binding.work();
        };
    }

    @Nullable BlockPos target(ServerLevel level) {
        var access = resolve(level);
        return access == null ? null : focus(access);
    }

    /** Called only after the bridge observed arrival. Check the actual focus as well as the stand cell. */
    boolean arrive(ServerLevel level, BlockPos expected) {
        var a = resolve(level);
        if (a == null || !focus(a).equals(expected)) return false;
        var npc = a.npc();
        Vec3 point = phase == Phase.MILK ? a.cow().getBoundingBox().getCenter() : Vec3.atCenterOf(expected);
        if (npc.distanceToSqr(point) > 9) return false;
        var eye=npc.getEyePosition();
        var aim=phase==Phase.POUR && level.getBlockEntity(expected) instanceof MilkVat
                ? MilkVatLayout.tapAim(expected,eye) : point;
        var hit = level.clip(new ClipContext(eye, aim, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, npc));
        if (hit.getType() != HitResult.Type.MISS && (phase == Phase.MILK || !expected.equals(hit.getBlockPos()))) return false;
        busy = true;
        var action = phase;
        change(Phase.HELD); // Any exception or ambiguous effect must not dispatch a second interaction.
        try {
            switch (action) {
                case PICKUP -> {
                    cargo = a.chest().removeItemNoUpdate(0);
                    mark(a.chest(), Phase.RETURN);
                    if (DairyTfc.bucket(cargo, false,milk)) change(Phase.MILK);
                }
                case MILK, POUR -> interact(level, a, action);
                case RETURN -> {
                    try {
                        a.chest().setItem(0, cargo);
                    } finally {
                        if (ItemStack.matches(cargo, a.chest().getItem(0))) cargo = ItemStack.EMPTY;
                    }
                    if (!cargo.isEmpty()) return false;
                    mark(a.chest(), Phase.DONE);
                    if (DairyTfc.bucket(a.chest().getItem(0), false,milk)) change(Phase.DONE);
                }
                default -> throw new IllegalStateException("inactive dairy order");
            }
        } finally {
            busy = false;
            setDirty();
        }
        return phase != action && phase != Phase.HELD;
    }

    private void interact(ServerLevel level, DairyAccess a, Phase action) {
        var actor = DairyTfc.adapter(level, a.npc());
        var hand = InteractionHand.MAIN_HAND;
        int uses = action==Phase.MILK?DairyTfc.uses(a.cow()):0;
        var tank = DairyTfc.tank(a.barrel());
        int before = tank.getFluidInTank(0).getAmount();
        actor.setItemInHand(hand, cargo);
        cargo = ItemStack.EMPTY;
        try {
            if (action == Phase.MILK) {
                actor.interactOn(a.cow(), hand);
            } else {
                var pos = binding.receiver();
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                pouring=actor;
                try {actor.gameMode.useItemOn(actor,level,actor.getMainHandItem(),hand,hit);}
                finally {pouring=null;}
            }
        } finally {
            // Always recover the actual post-event item, including a cancelled or exceptional call.
            cargo = actor.getMainHandItem();
            actor.setItemInHand(hand, ItemStack.EMPTY);
            if (!actor.getInventory().isEmpty()) heldInventory = actor.getInventory().save(new ListTag());
        }
        if (!heldInventory.isEmpty()) return;
        if (action == Phase.MILK) {
            if (DairyTfc.bucket(cargo, true,milk) && DairyTfc.uses(a.cow()) == uses + 1
                    && DairyTfc.cooldown(a.cow()) > 0 && !DairyTfc.ready(a.cow())) {
                a.cow().getPersistentData().putUUID(ORDER, binding.order());
                change(Phase.POUR);
            } else if (DairyTfc.bucket(cargo, false,milk) && DairyTfc.uses(a.cow()) == uses
                    && DairyTfc.cooldown(a.cow()) == 0) change(Phase.MILK);
        } else if (level.getBlockEntity(binding.receiver()) == a.barrel()
                && DairyTfc.bucket(cargo, false,milk) && DairyTfc.poured(tank, before,milk)) {
            DairyReceipt.write(level, a.barrel(), binding.order(), true,milk);
            change(Phase.RETURN);
        } else if (DairyTfc.bucket(cargo, true,milk) && tank.getFluidInTank(0).getAmount() == before) change(Phase.POUR);
    }

    @Override CompoundTag encode(CompoundTag root) {
        root.putString("Phase", phase.name());
        if (binding != null) {
            root.putUUID("Order", binding.order());
            root.putUUID("Town", binding.town());
            root.putUUID("Owner", binding.owner());
            root.putUUID("Vacancy", binding.vacancy());
            root.putUUID("Worker", worker());
            root.putUUID("Cow", animal());
            root.putLong("Core", binding.core().asLong());
            root.putLong("Work", binding.work().asLong());
            root.putLong("Barrel", binding.receiver().asLong());
        }
        if (pen!=null) {
            root.putUUID("Pen",pen);
            destination.write(root);
            root.putInt("Species",milk.ordinal());
            root.putLong("Started",started);
            root.putBoolean("Recalled",recalled);
        }
        if (!cargo.isEmpty()) root.put("Cargo", cargo.save(lookup));
        if (!heldInventory.isEmpty()) root.put("HeldInventory", heldInventory.copy());
        return root;
    }

    private static DairyJob load(CompoundTag tag, HolderLookup.Provider lookup) {
        var job = new DairyJob(lookup);
        try {
            header(tag);
            job.phase = Phase.valueOf(tag.getString("Phase"));
            if (job.phase != Phase.FREE) job.binding = new Binding(tag.getUUID("Order"), tag.getUUID("Town"),
                    tag.getUUID("Owner"), BlockPos.of(number(tag,"Core")), tag.getUUID("Vacancy"),
                    tag.getUUID("Worker"), BlockPos.of(number(tag,"Work")), tag.getUUID("Cow"),
                    BlockPos.of(number(tag,"Barrel")));
            if (tag.contains("Low") || tag.contains("Tap") || tag.contains("Capacity") || tag.contains("Species") || tag.contains("Pen") || tag.contains("Started") || tag.contains("Recalled")) {
                job.pen=tag.getUUID("Pen");
                job.destination=DairyDestination.load(tag);
                job.destination.verify(job.binding.receiver());
                job.milk=DairyTfc.Milk.load(tag);
                job.started=number(tag,"Started");
                job.recalled=tag.getBoolean("Recalled");
                if (job.binding==null || job.pen.equals(LandBook.NONE) || !tag.contains("Recalled",CompoundTag.TAG_BYTE)
                        || job.recalled && job.phase!=Phase.RETURN && job.phase!=Phase.DONE && job.phase!=Phase.HELD)
                    throw new IllegalArgumentException("invalid dairy pen");
            }
            if (tag.contains("Cargo")) job.cargo = ItemStack.parse(lookup, tag.get("Cargo")).orElseThrow();
            if (tag.contains("HeldInventory")) {
                if (job.phase != Phase.HELD) throw new IllegalArgumentException("unexpected held items");
                job.heldInventory = rows(tag, "HeldInventory", 41).copy();
            }
            boolean valid = switch (job.phase) {
                case FREE, PICKUP, DONE -> job.cargo.isEmpty();
                case HELD -> true;
                case MILK, RETURN, POUR -> DairyTfc.bucket(job.cargo, job.phase == Phase.POUR,job.milk);
            };
            if (!valid) throw new IllegalArgumentException("invalid dairy cargo");
        } catch (RuntimeException error) {
            job.quarantine(tag, error);
        }
        return job;
    }
}
