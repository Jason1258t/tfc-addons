package frontier;

import frontier.PrivatePayroll.Account;
import frontier.PrivatePayroll.State;
import frontier.SettlementService.Context;
import frontier.SettlementRoster.Town;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;

/** Server commands and shift checks for personally owned warehouse contracts. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class PrivateEmployment {
    static final String KEY="FrontierPrivate";
    private PrivateEmployment() {}
    public record View(long paid,long owed,long balance,int worked,String state) {}

    private static void require(boolean valid,String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    private static void authorize(Context c,boolean hiring) {
        require(c.level().getServer().isSameThread(),"нужен серверный поток");
        var current=SettlementService.context(c.actor(),BlockPos.of(c.town().core()),hiring);
        require(c.level()==current.level() && c.town()==current.town() && c.roster()==current.roster()
                && c.core()==current.core() && c.actor().getUUID().equals(c.town().owner())
                && c.actor().mayBuild() && c.actor().isAlive(),"нужно личное согласие владельца");
    }

    private static void access(Context c,BlockPos pos) {
        var core=BlockPos.of(c.town().core());
        require(Math.abs(pos.getX()-core.getX())<=64 && Math.abs(pos.getZ()-core.getZ())<=64
                && Math.abs(pos.getY()-core.getY())<=32 && c.level().hasChunkAt(pos)
                && c.level().getWorldBorder().isWithinBounds(pos) && c.level().mayInteract(c.actor(),pos),
                "нет доступа к месту");
    }

    static boolean marked(ChestBlockEntity chest) { return chest.getPersistentData().contains(KEY); }

    static boolean foreign(CompoundTag data,UUID player) {
        var tag=data.getCompound(KEY);
        return data.contains(KEY) && (!tag.hasUUID("Owner") || !player.equals(tag.getUUID("Owner")));
    }

    private static boolean foreign(ServerLevel level,BlockPos pos,UUID player) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)) return false;
        if (foreign(chest.getPersistentData(),player)) return true;
        var state=chest.getBlockState();
        if (!state.hasProperty(ChestBlock.TYPE) || state.getValue(ChestBlock.TYPE)==ChestType.SINGLE) return false;
        var other=pos.relative(ChestBlock.getConnectedDirection(state));
        return !level.hasChunkAt(other) || level.getBlockEntity(other) instanceof ChestBlockEntity second
                && foreign(second.getPersistentData(),player);
    }

    @SubscribeEvent public static void open(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel() instanceof ServerLevel level && foreign(level,event.getPos(),event.getEntity().getUUID())) {
            // LOWEST menu listeners never see an already cancelled chest interaction. Route only the
            // empty-hand gesture through the usual checked menu, keeping the chest itself closed.
            try { SupperCommand.inspect(event); }
            finally { event.setCanceled(true); }
        }
    }

    @SubscribeEvent public static void breakChest(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && foreign(level,event.getPos(),event.getPlayer().getUUID()))
            event.setCanceled(true);
    }

    static CompoundTag marker(UUID town,UUID owner,long pos) {
        var tag=new CompoundTag();
        tag.putUUID("Town",town);
        tag.putUUID("Owner",owner);
        tag.putLong("Pos",pos);
        return tag;
    }

    // Only the result of a normal item placement onto an empty site may receive a new title.
    public static void placeChest(Context c,BlockPos pos) {
        authorize(c,true);
        access(c,pos);
        TerritoryGuard.placement(c.actor(),pos);
        TerritoryGuard.site(c.actor(),c.town().id(),pos,false);
        var level=c.level();
        var actor=c.actor();
        var hand=actor.getMainHandItem();
        require(!c.roster().claimed(pos.asLong()) && actor.distanceToSqr(Vec3.atCenterOf(pos))<=16
                && hand.is(Items.CHEST) && hand.getComponentsPatch().isEmpty()
                && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above())
                && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                && level.mayInteract(actor,pos.below()),"держите обычный сундук и выберите свободное место рядом");
        for (Direction d:Direction.Plane.HORIZONTAL) {
            var adjacent=pos.relative(d);
            require(level.hasChunkAt(adjacent) && !(level.getBlockState(adjacent).getBlock() instanceof ChestBlock),
                    "нужен отдельный сундук");
        }
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(pos),Direction.UP,pos.below(),false);
        require(actor.gameMode.useItemOn(actor,level,hand,InteractionHand.MAIN_HAND,hit).consumesAction(),
                "установка не разрешена");
        var chest=SettlementService.farmChest(level,pos,actor);
        require(chest.isEmpty() && chest.getPersistentData().isEmpty(),"не удалось подтвердить новый сундук");
        TerritoryGuard.storage(actor,c.town().id(),pos,true);
        chest.getPersistentData().put(KEY,marker(c.town().id(),actor.getUUID(),pos.asLong()));
        chest.setChanged();
    }

    static boolean title(Town town,long pos,CompoundTag data) {
        var tag=data.getCompound(KEY);
        return !data.contains(SettlementImmigration.OWNER) && tag.hasUUID("Town") && tag.hasUUID("Owner")
                && town.id().equals(tag.getUUID("Town")) && town.owner().equals(tag.getUUID("Owner"))
                && SettlementData.number(tag,"Pos")==pos;
    }

    static boolean unused(Town town,long pos,CompoundTag data,boolean empty) {
        if (!empty || !title(town,pos,data)) return false;
        var tag=data.getCompound(KEY);
        if (!tag.contains("Contract")) return tag.equals(marker(town.id(),town.owner(),pos));
        if (!tag.hasUUID("Contract")) return false;
        var old=town.privateAccounts.get(tag.getUUID("Contract"));
        return old!=null && old.state()==State.CLOSED && (old.person().work()==pos
                || old.cash()==pos && old.owed()==0 && SettlementData.number(tag,"Paid")==old.paid());
    }

    private static ChestBlockEntity initial(Context c,BlockPos pos) {
        access(c,pos);
        TerritoryGuard.storage(c.actor(),c.town().id(),pos,false);
        var chest=SettlementService.farmChest(c.level(),pos,c.actor());
        require(unused(c.town(),pos.asLong(),chest.getPersistentData(),chest.isEmpty()),
                "нужен свой пустой сундук, установленный через private-place");
        return chest;
    }

    static void bind(CompoundTag data,UUID npc) {
        var tag=data.getCompound(KEY);
        tag.putUUID("Contract",npc);
        tag.putLong("Paid",0);
    }

    public static UUID sign(Context c,BlockPos bed,BlockPos work,BlockPos cash) {
        return sign(c,bed,work,cash,PrivatePayroll.ROLE);
    }

    static UUID sign(Context c,BlockPos bed,BlockPos work,BlockPos cash,String role) {
        authorize(c,true);
        require(PrivatePayroll.logistics(role),"Выберите кладовщика или курьера");
        var level=c.level();
        var town=c.town();
        var head=SettlementService.bedHead(level,bed);
        access(c,head);
        HomeResidence.validateBed(c,head);
        require(!level.getBlockState(head).getValue(BedBlock.OCCUPIED),"кровать занята");
        SettlementService.access(level,head);
        var source=initial(c,work);
        var box=initial(c,cash);
        var cell=SettlementService.access(level,work);
        UUID npc=UUID.randomUUID();
        var id=SettlementService.identity(level,town,npc);
        require(level.getWorldBorder().isWithinBounds(cell) && EasyNpcBridge.fresh(id,level)
                && level.getServer().getResourceManager().getResource(SettlementService.APPLICANT).isPresent(),
                "новый работник недоступен");
        var p=new SettlementResidency.Person(npc,head.asLong(),work.asLong(),"minecraft:chest",level.getGameTime(),
                role,SettlementResidency.Form.PRIVATE,SettlementResidency.Stage.SETTLED,
                new SettlementResidency.Contract(npc,c.actor().getUUID(),cash.asLong()));
        var a=c.roster().signPrivate(town,p);
        for (var chest:List.of(source,box)) {
            bind(chest.getPersistentData(),npc);
            chest.setChanged();
        }
        EasyNpcBridge.spawn(SettlementService.APPLICANT,level,Vec3.atBottomCenterOf(cell),id);
        require(confirm(level,town,a),"ожидается подтверждение нового жителя "+npc);
        return npc;
    }

    static boolean bound(Town town,Account a,long pos,CompoundTag data) {
        var tag=data.getCompound(KEY);
        return (a.cash()==pos || a.person().work()==pos) && title(town,pos,data)
                && tag.hasUUID("Contract") && a.npc().equals(tag.getUUID("Contract"));
    }

    private static ChestBlockEntity chest(ServerLevel level,Town town,Account a,long pos) {
        var chest=SettlementService.farmChest(level,BlockPos.of(pos),null);
        require(bound(town,a,pos,chest.getPersistentData()),"не подтверждён именной сундук");
        return chest;
    }

    record Box(Town town,Account account,Container chest,CompoundTag data,String spur) implements PrivatePayroll.Cash {
        Box(ServerLevel level,Town town,Account a) { this(town,a,PrivateEmployment.chest(level,town,a,a.cash())); }
        private Box(Town town,Account a,ChestBlockEntity chest) {
            this(town,a,chest,chest.getPersistentData(),"numismatics:spur");
        }
        public long receipt() {
            require(bound(town,account,account.cash(),data),"чужая или заменённая касса");
            return SettlementData.number(data.getCompound(KEY),"Paid");
        }
        public boolean debitOne(long next) {
            for (int i=0;i<chest.getContainerSize();i++) {
                var stack=chest.getItem(i);
                if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || stack.getCount()>stack.getMaxStackSize()
                        || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(spur)) continue;
                stack.shrink(1);
                data.getCompound(KEY).putLong("Paid",next);
                chest.setChanged();
                return true;
            }
            return false;
        }
    }

    static @Nullable Entity live(ServerLevel level,Town town,Account a) {
        var core=BlockPos.of(town.core());
        var head=BlockPos.of(a.person().bed());
        if (!level.hasChunkAt(core) || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !town.owner().equals(be.owner()) || !SettlementService.hiringOpen(be)
                || !SettlementService.bedHead(level,head).equals(head)
                || !level.getWorldBorder().isWithinBounds(head)
                || !level.getWorldBorder().isWithinBounds(BlockPos.of(a.person().work()))
                || !level.getWorldBorder().isWithinBounds(BlockPos.of(a.cash()))) return null;
        chest(level,town,a,a.person().work());
        if (new Box(level,town,a).receipt()!=a.paid()) return null;
        var found=EasyNpcBridge.find(a.npc(),level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(
                SettlementService.identity(level,town,a.npc()),level,found.handle())) return null;
        var e=EasyNpcBridge.entity(found.handle());
        return e!=null && e.getUUID().equals(a.npc()) && e.isAlive() && !e.isRemoved() ? e : null;
    }

    private static boolean confirm(ServerLevel level,Town town,Account a) {
        var e=live(level,town,a);
        if (e==null) return false;
        e.setCustomName(MailStaff.name(a.person().profession()));
        SettlementRoster.get(level).updatePrivate(town,a,a.transition(State.ACTIVE));
        ResidentClothes.wear(e,a.person().profession());
        return true;
    }

    private static boolean workTime(ServerLevel level) {
        return ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK;
    }

    public static boolean canWork(ServerLevel level,UUID npc,UUID employer) {
        if (!level.getServer().isSameThread() || !workTime(level) && !CourierJob.active(level,npc)) return false;
        var roster=SettlementRoster.get(level);
        var town=roster.townOf(npc);
        if (roster.quarantined() || town==null) return false;
        var a=town.privateAccounts.get(npc);
        try {
            return a!=null && a.available() && !a.lunches().pending() && a.employer().equals(employer) && a.person().equals(town.residence(npc))
                    && live(level,town,a)!=null;
        } catch (IllegalArgumentException unavailable) { return false; }
    }

    private static Account account(Context c,UUID npc) {
        authorize(c,false);
        var a=c.town().privateAccounts.get(npc);
        require(a!=null && a.employer().equals(c.actor().getUUID()),"нет личного договора");
        return a;
    }

    public static View view(Context c,UUID npc) {
        var a=account(c,npc);
        String state=a.state().name();
        if (a.retainsCash()) {
            try {
                if (new Box(c.level(),c.town(),a).receipt()!=a.paid()) state="HELD";
            } catch (IllegalArgumentException unavailable) { state="HELD"; }
        }
        if (a.lunches().phase()==LunchLedger.Phase.PAYING) state="HELD";
        return new View(a.paid(),a.owed(),a.balance(),a.worked(),state);
    }

    private static void settle(ServerLevel level,Town town,Account a) {
        var cash=new Box(level,town,a);
        PrivatePayroll.pay(SettlementRoster.get(level),town,a,cash);
    }

    public static View repay(Context c,UUID npc) {
        var a=account(c,npc);
        if (a.owed()>0) {
            access(c,BlockPos.of(a.cash()));
            settle(c.level(),c.town(),a);
        }
        return view(c,npc);
    }

    public static boolean dismiss(Context c,UUID npc) {
        var a=account(c,npc);
        if (a.state()==State.CLOSED) return true;
        a.lunches().requireDismissal();
        require(!CourierJob.pending(c.level(),npc),"Сначала завершите доставку или верните груз.");
        if (a.state()==State.ACTIVE)
            a=c.roster().updatePrivate(c.town(),a,a.transition(State.RETIRING));
        require(a.state()==State.RETIRING,"житель ещё не подтверждён");
        return retire(c.level(),c.town(),a);
    }

    private static boolean retire(ServerLevel level,Town town,Account a) {
        if (!EasyNpcBridge.retire(SettlementService.identity(level,town,a.npc()),level)) return false;
        SettlementRoster.get(level).updatePrivate(town,a,a.transition(State.CLOSED));
        return true;
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime()%PrivatePayroll.STEP!=0) return;
        var roster=SettlementRoster.get(level);
        if (roster.quarantined()) return;
        var shifts=new ArrayList<Account>();
        for (var town:roster.towns()) for (var p:town.settlers()) {
            var a=town.privateAccounts.get(p.npc());
            if (a==null) continue;
            try {
                switch (a.state()) {
                    case ARRIVING -> confirm(level,town,a);
                    case RETIRING -> retire(level,town,a);
                    case ACTIVE -> {
                        if (!a.available() || a.last()>=level.getGameTime()) continue;
                        if (canWork(level,a.npc(),a.employer())) shifts.add(a);
                    }
                    case CLOSED -> {}
                }
            } catch (IllegalArgumentException unavailable) {
                // A missing anchor is never recreated and a missed observation earns no retroactive pay.
            }
        }
        if (shifts.isEmpty()) return;
        // Persist all observed work and newly earned obligations before touching any physical money.
        var due=new ArrayList<Account>();
        roster.journal.atomic(()->{
            for (var a:shifts) {
                var town=roster.townOf(a.npc());
                if (town==null || town.privateAccounts.get(a.npc())!=a) continue;
                var next=roster.updatePrivate(town,a,a.observe(level.getGameTime(),true));
                if (next.owed()>0) due.add(next);
            }
        });
        for (var a:due) {
            var town=roster.townOf(a.npc());
            if (town==null || town.privateAccounts.get(a.npc())!=a) continue;
            try { settle(level,town,a); }
            catch (IllegalArgumentException unavailable) { /* obligation remains until explicit repayment */ }
        }
    }
}
