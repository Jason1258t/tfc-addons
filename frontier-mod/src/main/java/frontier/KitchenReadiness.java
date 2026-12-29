package frontier;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.StringJoiner;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.jetbrains.annotations.Nullable;

/** A read-only view of one current counter. Starting a new batch retires the previous tray. */
public final class KitchenReadiness {
    public record Report(boolean served, int fresh, boolean route, @Nullable UUID meal, @Nullable UUID cook,
                         @Nullable BlockPos store, String reason) {
        public boolean food() { return fresh>0; }
        public boolean ready() { return served && food() && route; }
    }

    /** Last signed sale and ability to take the next order are independent of leftover prepared food. */
    public record Orders(boolean served,int sold,boolean canPrepare,boolean route,@Nullable UUID meal,
                         @Nullable UUID cook,@Nullable BlockPos store,String reason) {
        public boolean ready() { return served && canPrepare && route; }
    }

    private static Orders unavailable(String reason) {
        return new Orders(false,0,false,false,null,null,null,reason);
    }

    public static Orders orders(ServerPlayer owner,BlockPos core) {
        return orders(owner,core,null,null);
    }

    /** Supply cook and counter for the initial order, before any previous issuance is available. */
    public static Orders orders(ServerPlayer owner,BlockPos core,@Nullable UUID cook,@Nullable BlockPos store) {
        return orders(owner,core,cook,store,1);
    }

    public static boolean canPreparePair(ServerPlayer owner,BlockPos core,UUID cook,BlockPos store) {
        var pair=orders(owner,core,cook,store,2);
        return pair.canPrepare() && pair.route();
    }

    public static Orders orders(ServerPlayer owner,BlockPos core,@Nullable UUID cook,@Nullable BlockPos store,int count) {
        if (count!=1 && count!=2) return unavailable("Выберите одну или две порции");
        var level=owner.serverLevel();
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        if ((cook==null)!=(store==null) || !loaded(level,core) || !owner.isAlive() || owner.isSpectator()
                || !owner.mayBuild() || owner.distanceToSqr(Vec3.atCenterOf(core))>4096
                || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !owner.getUUID().equals(be.owner()) || !SettlementService.hiringOpen(be))
            return unavailable("Нужна действующая фактория и её владелец");
        try {
            var roster=SettlementRoster.get(level);
            var town=roster.town(core.asLong());
            if (town==null || roster.quarantined() || !owner.getUUID().equals(town.owner()))
                return unavailable("Проверьте поселение и договор повара");
            var list=KitchenJob.orders(level,owner.getUUID(),town.id(),core);
            if (store==null) {
                var visited=new HashSet<BlockPos>();
                Orders best=unavailable("Оформите заказ у местного повара");
                for (var b:list) {
                    if (!visited.add(b.store())) continue;
                    var r=counter(owner,be,town,b.cook(),b.store(),list,count);
                    if (r.ready()) return r;
                    if (best.store()==null || !best.served() && r.served()) best=r;
                }
                return best;
            }
            return counter(owner,be,town,cook,store,list,count);
        } catch (RuntimeException | LinkageError missing) {
            return unavailable("Сверьте кухню, заказ и квитанции");
        }
    }

    private static Orders counter(ServerPlayer owner,FactoriaCoreBlockEntity core,SettlementRoster.Town town,
                                  UUID cook,BlockPos store,List<KitchenAccess.Binding> history,int count) {
        var level=owner.serverLevel();
        var resident=town.resident(cook);
        var role=resident==null ? null : town.vacancy(resident.vacancy());
        if (role==null || !loaded(level,store) || !loaded(level,BlockPos.of(role.work()))
                || !SettlementService.available(level,role)) return unavailable("Проверьте занятость, жильё и работу повара");
        var b=new KitchenAccess.Binding(new UUID(0,0),town.id(),owner.getUUID(),cook,role.id(),
                core.getBlockPos(),BlockPos.of(role.work()),store,true);
        var a=KitchenAccess.check(level,b,owner,true);
        if (a==null) return unavailable("Нужны повар и закреплённый за владельцем местный сундук");
        UUID meal=null;
        int sold=0;
        for (var order:history) {
            if (!order.store().equals(store) || !order.cook().equals(cook) || !order.vacancy().equals(role.id())
                    || !order.pot().equals(b.pot())) continue;
            int mask=KitchenJob.issued(level,order.order());
            int waste=KitchenJob.discarded(level,order.order());
            if (KitchenJob.superseded(level,order)) {
                RestaurantCounter.confirmed(Restaurant.journal(level),order.order(),order.reservation(),mask,waste);
            } else {
                if (!KitchenJob.witnessed(level,order,a)) throw new IllegalStateException("Проверка прилавка");
                var till=Restaurant.till(level,order,a.store());
                till.inspect(item->detached(level,item));
                if (mask!=till.soldMask() || waste!=till.discardedMask()) throw new IllegalStateException("Сверьте выдачу");
            }
            if (mask==0) continue;
            meal=order.order();
            sold=Integer.bitCount(mask);
            break;
        }
        boolean route=approach(level,core,store);
        String problem=preparation(level,town,b,a,count);
        // A pair always required both checks, including the plain bowl in the single-serving check.
        // Run the pair first so its missing quantities are not truncated to one serving.
        if (problem==null && count==2) problem=preparation(level,town,b,a,1);
        String reason=problem!=null ? problem : !route ? "Проверьте путь от поста к прилавку"
                : sold==0 ? "Кухня готова принять первый заказ" : "Выдача подтверждена, кухня готова к следующему заказу";
        return new Orders(sold>0,sold,problem==null,route,meal,cook,store,reason);
    }

    private static String preparation(ServerLevel level,SettlementRoster.Town town,KitchenAccess.Binding b,KitchenAccess a,int count) {
        try {
            if (!KitchenJob.free(level,a,b)) return "Повар, рабочее место или прилавок уже заняты";
            var tray=a.store().getPersistentData().getCompound(RestaurantCounter.KEY);
            if (tray.hasUUID("Meal") && KeeperLunch.serving(level,town,tray.getUUID("Meal")))
                return "Дождитесь возврата миски работником";
            boolean refill=KitchenJob.refill(level,b,a);
            if (refill && count==2) return "Сначала разлейте оставшуюся порцию по отдельному заказу";
            if (!refill && !KitchenTfc.ready(a.pot(),true)) return "Освободите котелок и проверьте воду и топливо";
            int size=a.store().getContainerSize();
            var copy=pantryCopy(level,a.store());
            var image=FarmInventory.copy(copy,size,ignored->-1);
            var heat=refill?KitchenTfc.Fire.ADD:KitchenTfc.fire(a.pot(),level);
            var basket=KitchenJob.basket(image,size,true,count,refill,(s,id)->KitchenTfc.is(s,id)
                    && (!id.startsWith("tfc:food/") || KitchenTfc.fresh(s)),heat);
            if (!basket.missing().isEmpty()) {
                var missing=new ArrayList<>(basket.missing());
                if (count==2 && !missing.contains(KitchenTfc.BOWL)) {
                    // Two named bowls satisfy the pair but not the required single-serving check.
                    // Include that need now instead of waiting for the vegetables to arrive.
                    var bowls=FarmInventory.copy(copy,size,ignored->-1);
                    missing.addAll(KitchenJob.basket(bowls,size,true,1,true,KitchenTfc::is).missing());
                }
                return shortage(missing);
            }
            var water=refill?KitchenWater.FULL:KitchenWater.take(a.pot(),image,size);
            int space=0;
            for (int i=0;i<size;i++) if (image.get(i).isEmpty()) space++;
            if (space<count+(water.carried()?1:0)) return "Освободите место для посуды";
            return refill || KitchenTfc.recipe(level,a.pot(),basket.items(),water,heat,true) ? null
                    : "Проверьте рецепт TFC, топливо и защиту котелка от дождя";
        } catch (IllegalStateException|IllegalArgumentException issue) {
            return issue.getMessage()==null ? "Сверьте кухню и квитанции" : issue.getMessage();
        }
    }

    static String shortage(List<String> missing) {
        var amounts=new LinkedHashMap<String,Integer>();
        for (String id:missing) amounts.merge(id,1,Integer::sum);
        var text=new StringJoiner(", ","Донесите в сундук кухни · ","");
        for (var entry:amounts.entrySet()) {
            var name=switch (entry.getKey()) {
                case "tfc:food/carrot" -> "свежая морковь";
                case "tfc:food/cabbage" -> "свежая капуста";
                case "tfc:wood/log/oak" -> "дубовое полено";
                case KitchenTfc.BOWL -> "обычная керамическая миска";
                default -> "припасы";
            };
            text.add(name+" ×"+entry.getValue());
        }
        return text.toString();
    }

    static net.minecraft.world.SimpleContainer pantryCopy(ServerLevel level,net.minecraft.world.Container store) {
        int size=store.getContainerSize();
        var copy=new net.minecraft.world.SimpleContainer(size);
        for (int i=0;i<size;i++) {
            var item=store.getItem(i);
            if (!item.isEmpty()) copy.setItem(i,detached(level,item));
        }
        return copy;
    }

    private KitchenReadiness() {}

    private static Report missing(String reason) {
        return new Report(false,0,false,null,null,null,reason);
    }

    public static Report inspect(ServerPlayer owner,BlockPos core) {
        var level=owner.serverLevel();
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        if (!loaded(level,core)) return missing("Дождитесь загрузки фактории");
        if (!owner.isAlive() || owner.isSpectator() || !owner.mayBuild()
                || owner.distanceToSqr(Vec3.atCenterOf(core))>4096
                || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !owner.getUUID().equals(be.owner()) || !SettlementService.hiringOpen(be))
            return missing("Нужна действующая фактория и её владелец");
        try {
            var roster=SettlementRoster.get(level);
            var town=roster.town(core.asLong());
            if (town==null || roster.quarantined() || !owner.getUUID().equals(town.owner()))
                return missing("Проверьте поселение и договор повара");
            var best=missing("Поручите повару приготовить две порции и откройте прилавок");
            for (var b:KitchenJob.latest(level,owner.getUUID(),town.id(),core)) {
                if (b.reservation()!=null) continue; // Reserved orders are not unallocated K4 stock.
                if (!loaded(level,b.store()) || !loaded(level,b.pot())) {
                    if (best.meal()==null) best=missing("Дождитесь загрузки кухни");
                    continue;
                }
                var access=KitchenAccess.check(level,b,owner,true);
                if (access==null || !KitchenJob.witnessed(level,b,access)) {
                    if (best.meal()==null) best=missing("Проверьте повара, котелок, прилавок и права на склад");
                    continue;
                }
                Restaurant.Menu status;
                try {
                    status=Restaurant.till(level,b,access.store()).inspect(item->detached(level,item));
                } catch (IllegalArgumentException | IllegalStateException unavailable) {
                    if (best.meal()==null) best=missing(unavailable.getMessage());
                    continue;
                }
                boolean route=approach(level,be,b.store());
                String reason=status.sold()==0 ? "Продайте первую порцию у прилавка"
                        : status.available()==0 ? "На прилавке нет свежей порции"
                        : !route ? "Проверьте путь от поста к прилавку, двери и загрузку дороги" : "Порция выдана, еда и путь доступны";
                var report=new Report(status.sold()>0,status.available(),route,b.order(),b.cook(),b.store(),reason);
                if (report.ready()) return report;
                if (best.meal()==null || score(report)>score(best)) best=report;
            }
            return best;
        } catch (RuntimeException | LinkageError unavailable) {
            return missing("Требуется сверка кухни и квитанций");
        }
    }

    private static int score(Report r) {
        return (r.served()?4:0)+(r.food()?2:0)+(r.route()?1:0);
    }

    // Ordinary ItemStack.copy() can share a mutable TFC food component with the original.
    // Rebuild a detached view using the raw stream codec before evaluating freshness or saving.
    static ItemStack detached(ServerLevel level,ItemStack stack) {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buffer,stack);
            return ItemStack.STREAM_CODEC.decode(buffer);
        } finally { buffer.release(); }
    }

    private static boolean loaded(ServerLevel level,BlockPos p) {
        return level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                && level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null;
    }

    private static boolean clear(ServerLevel level,BlockPos p,AABB body) {
        if (!loaded(level,p)) return false;
        var state=level.getBlockState(p);
        if (!state.getFluidState().isEmpty() || state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN))
            return false;
        return state.getCollisionShape(level,p).toAabbs().stream().noneMatch(body::intersects);
    }

    private static final AABB BODY=new AABB(.19,0,.19,.81,1,.81);

    private static boolean stand(ServerLevel level,BlockPos feet) {
        return loaded(level,feet.below()) && level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP)
                && clear(level,feet,BODY) && clear(level,feet.above(),BODY);
    }

    // Orthogonal steps, including a one-block change of elevation. Sweep both sides of the edge.
    private static boolean edge(ServerLevel level,BlockPos from,BlockPos to,Direction dir) {
        var a=from.atY(Math.max(from.getY(),to.getY()));
        var b=to.atY(a.getY());
        var out=BODY.expandTowards(dir.getStepX(),0,dir.getStepZ());
        var in=BODY.expandTowards(-dir.getStepX(),0,-dir.getStepZ());
        return clear(level,a,out) && clear(level,a.above(),out) && clear(level,b,in) && clear(level,b.above(),in);
    }

    private static boolean approach(ServerLevel level,FactoriaCoreBlockEntity core,BlockPos store) {
        var layout=core.postLayout();
        var open=new PriorityQueue<BlockPos>(Comparator.comparingInt(store::distManhattan));
        if (layout!=null) {
            var start=layout.customer();
            if (stand(level,start)) open.add(start);
        } else {
            for (var d:Direction.Plane.HORIZONTAL) {
                var p=core.getBlockPos().relative(d);
                if (stand(level,p)) open.add(p);
            }
        }
        return path(level,core.getBlockPos(),store,open,true);
    }

    // Before reserving a worker's meal, check the exact cells ResidentRoutines will request.
    // Reuse the loaded terrain probe. Only the routine can start real Easy NPC navigation.
    static boolean cookRoute(ServerLevel level,BlockPos core,BlockPos cook,BlockPos store,BlockPos pot) {
        var pickup=ResidentRoutines.adjacent(level,store);
        var stove=ResidentRoutines.adjacent(level,pot);
        if (pickup==null || stove==null || !stand(level,cook)) return false;
        int range=ResidentRoutinePolicy.get().maxRouteDistance;
        if (cook.distSqr(pickup)>(double)range*range || pickup.distSqr(stove)>(double)range*range) return false;
        var open=new PriorityQueue<BlockPos>(Comparator.comparingInt(pickup::distManhattan));
        open.add(cook);
        if (!path(level,core,pickup,open,false)) return false;
        open=new PriorityQueue<>(Comparator.comparingInt(stove::distManhattan));
        open.add(pickup);
        return path(level,core,stove,open,false);
    }

    private static boolean path(ServerLevel level,BlockPos core,BlockPos target,PriorityQueue<BlockPos> open,boolean adjacent) {
        var seen=new HashSet<>(open);
        while (!open.isEmpty() && seen.size()<4096) {
            var pos=open.remove();
            if (pos.getY()==target.getY() && pos.distManhattan(target)==(adjacent?1:0)) return true;
            for (var d:Direction.Plane.HORIZONTAL) {
                var next=pos.relative(d);
                for (int dy:List.of(0,-1,1)) {
                    var p=next.above(dy);
                    if (seen.contains(p) || adjacent && p.equals(target) || !p.closerThan(core,65)
                            || !stand(level,p) || !edge(level,pos,p,d)) continue;
                    seen.add(p);
                    open.add(p);
                }
            }
        }
        return false;
    }
}
