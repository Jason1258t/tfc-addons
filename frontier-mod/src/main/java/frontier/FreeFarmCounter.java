package frontier;

import frontier.FarmAccess.Site;
import frontier.FarmAccess.Terms;
import frontier.FarmMarket.Action;
import frontier.FarmMarket.Request;
import java.util.UUID;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/** Seeds and dated field produce. Slot zero is the farmer's explicit surplus input, other slots are private. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class FreeFarmCounter {
    static final Terms TERMS = new Terms(0,0,6,3);
    private FreeFarmCounter() {}
    public record Offer(UUID lot, ItemStack item, int available, long price) {}

    public static void rate(ServerPlayer owner, BlockPos pos, int bps) {
        if (bps<0 || bps>10000 || !owner.mayBuild() || !owner.serverLevel().mayInteract(owner,pos)
                || !unclaimed(owner.serverLevel(),pos))
            throw new IllegalArgumentException("Проверьте права на факторию и размер налога.");
        var c=SettlementService.context(owner,pos,true);
        if (!owner.getUUID().equals(c.core().owner()))
            throw new IllegalArgumentException("Ставку устанавливает владелец фактории.");
        var data=c.core().getPersistentData();
        FarmTax.read(data,c.level().getGameTime()/24000L).schedule(data,bps);
        c.core().setChanged();
    }

    private enum Quality { SALEABLE, SPOILED, UNSUPPORTED }

    /** Inspect a copy only. Never change the date on an offered stack or re-evaluate freshness in journal replay. */
    private static Quality quality(ItemStack stack) {
        if (stack.isEmpty()) return Quality.UNSUPPORTED;
        var id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (id.equals("tfc:seeds/cabbage") && stack.getComponentsPatch().isEmpty()) return Quality.SALEABLE;
        if (!id.equals("tfc:food/cabbage") && !id.equals("tfc:food/carrot")) return Quality.UNSUPPORTED;
        for (var entry:stack.getComponentsPatch().entrySet()) {
            var key=BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            if (key==null || !key.toString().equals("tfc:food") || entry.getValue().isEmpty()) return Quality.UNSUPPORTED;
        }
        try {
            var api=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
            var type=Class.forName("net.dries007.tfc.common.component.food.IFood");
            var food=api.getMethod("get",ItemStack.class).invoke(null,stack.copy());
            if (food==null) return Quality.UNSUPPORTED;
            if ((boolean)type.getMethod("isRotten").invoke(food)) return Quality.SPOILED;
            return (long)type.getMethod("getCreationDate").invoke(food)>=0 ? Quality.SALEABLE : Quality.UNSUPPORTED;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return Quality.UNSUPPORTED;
        }
    }

    static boolean product(ItemStack stack) { return quality(stack)==Quality.SALEABLE; }

    // Public, unclaimed pilot only. Never infer permission on a protected plot from the farmer's role.
    private static boolean unclaimed(ServerLevel level,BlockPos... positions) {
        if (!ModList.get().isLoaded("ftbchunks")) return true;
        try {
            String prefix="dev.ftb.mods.ftbchunks.api.";
            Object api=Class.forName(prefix+"FTBChunksAPI").getMethod("api").invoke(null);
            var type=Class.forName(prefix+"FTBChunksAPI$API");
            if (!(boolean)type.getMethod("isManagerLoaded").invoke(api)) return false;
            Object manager=type.getMethod("getManager").invoke(api);
            var key=Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            var getter=Class.forName(prefix+"ClaimedChunkManager").getMethod("getChunk",key);
            for (var pos:positions)
                if (getter.invoke(manager,key.getConstructor(Level.class,BlockPos.class).newInstance(level,pos))!=null)
                    return false;
            return true;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            return false;
        }
    }

    static @Nullable Site site(ServerLevel level, @Nullable ServerPlayer buyer, UUID npc) {
        return inspect(level,buyer,npc,true);
    }

    static boolean canApproach(ServerLevel level,UUID npc,BlockPos work) {
        var candidate=inspect(level,null,npc,false);
        return candidate!=null && candidate.work().equals(work);
    }

    static boolean away(double squared) { return !(squared<=36); }

    // Only report absence, never the stock, address or an executable quote.
    static boolean away(ServerLevel level,UUID npc) {
        var site=inspect(level,null,npc,false);
        return site!=null && away(site.farmer().distanceToSqr(Vec3.atCenterOf(site.work())));
    }

    // All transactions still require the seller to be present at site().
    private static @Nullable Site inspect(ServerLevel level,@Nullable ServerPlayer buyer,UUID npc,boolean present) {
        var roster=SettlementRoster.get(level);
        var town=roster.townOf(npc);
        if (roster.quarantined() || town==null || town.resident(npc)!=null) return null;
        var person=town.independent(npc);
        if (person==null || !npc.equals(person.lotOwner())) return null;
        var work=BlockPos.of(person.work());
        var core=BlockPos.of(town.core());
        if (!level.hasChunkAt(core) || !level.hasChunkAt(work) || !level.getWorldBorder().isWithinBounds(work)
                || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !town.owner().equals(be.owner()) || !SettlementService.hiringOpen(be)) return null;
        var data=be.getPersistentData();
        long period=level.getGameTime()/24000L;
        int bps;
        try {bps=FarmTax.read(data,period).current();}
        catch (IllegalArgumentException | IllegalStateException damaged) {return null;}
        if (buyer!=null && (buyer.level()!=level || !buyer.isAlive() || buyer.isSpectator()
                || buyer.distanceToSqr(Vec3.atCenterOf(work))>36 || !level.mayInteract(buyer,work))) return null;
        var entity=level.getEntity(npc);
        if (entity==null || !entity.isAlive() || entity.isRemoved() || present && away(entity.distanceToSqr(Vec3.atCenterOf(work)))
                || !unclaimed(level,core,work,entity.blockPosition())) return null;
        var found=EasyNpcBridge.find(npc,level);
        var identity=new VisitorIdentity(npc,town.owner(),level.dimension().location().toString(),core);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(identity,level,found.handle())
                || EasyNpcBridge.entity(found.handle())!=entity) return null;
        try {
            var chest=SettlementService.farmChest(level,work,null);
            if (!SettlementImmigration.owns(chest.getPersistentData(),npc)) return null;
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
        var cash=town.treasury()==null ? null : BlockPos.of(town.treasury());
        return new Site(town.id(),entity,work,cash,period,bps,TERMS);
    }

    private static @Nullable Site authorize(ServerLevel level,@Nullable ServerPlayer player,Request q) {
        Site s=site(level,player,q.farmer());
        if (s==null) return null;
        return switch (q.action()) {
            case STOCK -> player==null && product(((ChestBlockEntity)level.getBlockEntity(s.work())).getItem(0)) ? s : null;
            case BUY -> {
                if (player==null || q.unitSpur()!=TERMS.unitSpur()) yield null;
                var v=FarmMarket.views(level,q.farmer()).stream().filter(row->q.link().equals(row.lot())).findFirst().orElse(null);
                // Withhold consent for a new sale while still allowing an exact receipt replay.
                yield v!=null && product(v.stock()) ? s
                    : new Site(s.town(),s.farmer(),s.work(),s.treasury(),s.period(),s.rateBps(),null);
            }
            case RECALL -> {
                var v=FarmMarket.views(level,q.farmer()).stream().filter(row->q.link().equals(row.lot())).findFirst().orElse(null);
                yield player==null && v!=null && q.link().equals(v.lot()) && v.reserved()==0
                    && quality(v.stock())==Quality.SPOILED ? s : null;
            }
            case CLOSE -> {
                if (player!=null) yield null;
                if (s.treasury()!=null) {
                    var book=SettlementPayroll.get(level);
                    if (book.quarantined() || book.held(SettlementRoster.get(level).town(s.town()).core())
                            || !unclaimed(level,s.treasury())) yield null;
                }
                yield s;
            }
            default -> null;
        };
    }

    public static Offer offer(ServerPlayer player, UUID npc) {
        return offers(player,npc).getFirst();
    }

    public static List<Offer> offers(ServerPlayer player, UUID npc) {
        var level=player.serverLevel();
        var s=site(level,player,npc);
        if (s==null) throw new IllegalArgumentException("Проверьте рынок, ставку и доступ к фермеру у сундука.");
        var rows=FarmMarket.views(level,npc).stream()
                .filter(v->v.period()==s.period() && v.rateBps()==s.rateBps() && v.taxDue()==0
                        && v.available(TERMS)>0 && product(v.stock()))
                .map(v->new Offer(v.lot(),v.stock().copyWithCount(1),v.available(TERMS),TERMS.unitSpur())).toList();
        if (rows.isEmpty()) throw new IllegalArgumentException("У фермера сейчас нет предложения.");
        return rows;
    }

    public static FarmMarket.Result buy(ServerPlayer player,UUID farmer,UUID lot,int count,UUID id) {
        return FarmMarket.execute(player.serverLevel(),player,FreeFarmCounter::authorize,
                new Request(id,farmer,Action.BUY,lot,count,TERMS.unitSpur(),-1));
    }

    enum Turn { WAIT, APPROACH, TRADE, CLOSE }

    static Turn turn(List<FarmMarket.View> rows,long period,double distanceSquared) {
        boolean due=!rows.isEmpty() && rows.getFirst().period()<period;
        if (!away(distanceSquared)) return due?Turn.CLOSE:Turn.TRADE;
        return due?Turn.APPROACH:Turn.WAIT;
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime()%20!=0) return;
        var roster=SettlementRoster.get(level);
        if (roster.quarantined()) return;
        var towns=roster.towns();
        if (towns.isEmpty()) return;
        long turn=level.getGameTime()/20;
        var town=towns.get((int)(turn%towns.size()));
        var farmers=town.residences().stream().filter(p->town.independent(p.npc())!=null).toList();
        if (farmers.isEmpty()) return;
        var npc=farmers.get((int)((turn/towns.size())%farmers.size())).npc();
        var s=inspect(level,null,npc,false);
        if (s==null) return;
        List<FarmMarket.View> rows;
        try {
            rows=FarmMarket.rows(level,npc,true);
        } catch (IllegalStateException held) {
            return; // Offer inspection reports the reason. Never re-stock a disputed lot.
        }
        switch (turn(rows,s.period(),s.farmer().distanceToSqr(Vec3.atCenterOf(s.work())))) {
            case WAIT -> { return; }
            case APPROACH -> {
                FarmClosingWalk.request(level,s);
                return;
            }
            case CLOSE -> {
                FarmMarket.execute(level,null,FreeFarmCounter::authorize,
                        new Request(rows.getFirst().closeId(),npc,Action.CLOSE,null,0,0,-1));
                return;
            }
            case TRADE -> {}
        }
        var pending=((ChestBlockEntity)level.getBlockEntity(s.work())).getItem(0);
        if (product(pending) && rows.stream().noneMatch(v->v.stock().is(pending.getItem()))) {
            FarmMarket.execute(level,null,FreeFarmCounter::authorize,
                    new Request(UUID.randomUUID(),npc,Action.STOCK,null,0,0,-1));
            return;
        }
        for (var view:rows) if (view.reserved()==0 && quality(view.stock())==Quality.SPOILED) {
            var result=FarmMarket.execute(level,null,FreeFarmCounter::authorize,
                    new Request(UUID.randomUUID(),npc,Action.RECALL,view.lot(),0,0,-1));
            if (!"NO_SPACE".equals(result.status())) return;
        }
    }
}
