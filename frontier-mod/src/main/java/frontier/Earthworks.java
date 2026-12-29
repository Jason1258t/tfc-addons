package frontier;

import frontier.FieldAccess.Plot;
import static frontier.FieldGround.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.common.ItemAbilities;
import net.minecraft.world.item.ItemStack;

import net.minecraft.world.item.context.UseOnContext;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** One standing instruction per farmer. Re-survey real terrain after each operation, including after reload. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class Earthworks extends SettlementData {
    private final Map<UUID,Site> sites=new LinkedHashMap<>();
    private boolean stepping;
    private static Earthworks book(ServerLevel level) {
        return get(level,"frontier_irrigation",Earthworks::new,(tag,lookup)->load(tag));
    }

    private static final class Site {
        final Plot plot;
        final BlockPos end,outlet;
        final List<BlockPos> beds,area;
        final int min,max,layout;
        FieldLedger.Job walk;
        boolean ready;
        // Only explicitly approved, still unworked positions in the persisted Beds order.
        long till;
        String status="Осмотр";
        Site(Plot p,BlockPos end,int min,int max,BlockPos outlet,List<BlockPos> selected,int layout) {
            plot=p;
            this.layout=layout;
            this.end=end;
            this.min=min;
            this.max=max;
            this.outlet=outlet;
            if (selected==null) {
                long width=1+Math.abs((long)p.soil().getX()-end.getX());
                long depth=1+Math.abs((long)p.soil().getZ()-end.getZ());
                if (p.soil().getY()!=end.getY() || width>WaterPlan.LIMIT || width*depth>WaterPlan.LIMIT)
                    throw new IllegalArgumentException("Для подготовки нужно 1–36 клеток на одной высоте");
                beds=BlockPos.betweenClosedStream(p.soil(),end).map(BlockPos::immutable).toList();
                if (outlet!=null && beds.stream().noneMatch(b->b.distManhattan(outlet)<=4))
                    throw new IllegalArgumentException("Водозабор слишком далеко");
            } else {
                if (end!=null || selected.isEmpty() || selected.size()>WaterPlan.LIMIT
                        || !p.soil().equals(selected.getFirst()) || new HashSet<>(selected).size()!=selected.size()
                        || selected.stream().anyMatch(b->b.getY()!=p.soil().getY() || outlet!=null && !IrrigationForecast.reaches(outlet,b)))
                    throw new IllegalArgumentException("Выберите от 1 до 36 разных грядок в пределах подачи");
                beds=selected.stream().map(BlockPos::immutable).toList();
            }
            if (min<0 || max>100 || min>max || outlet!=null && (outlet.getY()!=p.soil().getY() || beds.contains(outlet)))
                throw new IllegalArgumentException("Нужны границы 0–100 и водозабор рядом с полем на той же высоте");
            if (layout!=0) {
                if (selected==null) throw new IllegalArgumentException("Для схемы нужны точные грядки");
                var shape=FieldLayout.restore(layout,beds);
                if (!(shape.dry()?outlet==null:shape.valve().equals(outlet)))
                    throw new IllegalArgumentException("Расположение грядок не совпадает со схемой");
            }
            area=new ArrayList<>(beds);
            if (outlet!=null) area.add(outlet);
        }
        void stop() {
            if (walk!=null) walk.route.stop();
            walk=null;
        }
        boolean occupied(ServerLevel l) {
            var fields=FieldLedger.get(l);
            return fields.quarantined() || fields.busy || fields.jobs.values().stream().anyMatch(j -> !j.plan.done()
                    && (j.plot.farmer().equals(plot.farmer()) || j.plan.beds.stream().anyMatch(b->area.contains(b.plot.soil()))))
                    || SowingJob.busy(l,plot.farmer()) || area.stream().anyMatch(p->SowingJob.reserved(l,p));
        }
        FieldAccess access(ServerPlayer actor) {
            var l=actor.serverLevel();
            FieldAccess a=null;
            for (var p:area) {
                a=FieldAccess.check(l,plot.at(p),actor);
                if (a==null || !l.hasChunksAt(p.offset(-4,-2,-4),p.offset(4,2,4))
                        || !l.mayInteract(actor,p.below()) || !l.isInWorldBounds(p.below(2))
                        || !l.isInWorldBounds(p.above(2))
                        || !CourierAccess.permitted(l,actor,new BlockPos[]{p.below(),p,p.above()}))
                    throw new IllegalArgumentException("Нет доступа к участку "+p.toShortString());
            }
            return a;
        }
        boolean approach(ServerLevel l,FieldAccess a,BlockPos p) {
            return approach(l,a,p,p);
        }
        boolean approach(ServerLevel l,FieldAccess a,BlockPos p,BlockPos target) {
            if (walk==null || !walk.plot.soil().equals(p)) {
                stop();
                walk=new FieldLedger.Job(plot.at(p));
            }
            if (walk.route.approach(l,walk,a.npc(),target)) {
                stop();
                return true;
            }
            status=walk.status;
            if (!"MOVING".equals(status)) stop();
            return false;
        }
        void advance(ServerPlayer owner) {
            var l=owner.serverLevel();
            if (Territory.get(l).field(plot.town(),plot.owner(),plot.farmer(),beds,outlet,false)==null)
                throw new IllegalStateException("Нужно повторно сверить границы поля");
            var a=access(owner);
            var chest=a.chest();
            var s=survey(l,chest,beds,min,max,outlet,end==null,layout!=0);
            status=s.summary();
            if (layout!=0) {
                if ((s.till() & ~till)!=0)
                    throw new IllegalStateException("Грядки изменились. Снова подтвердите вспашку по схеме");
                till=s.till();
                if (till!=0) {
                    var shape=FieldLayout.restore(layout,beds);
                    FieldLayout.verify(SettlementService.context(owner,plot.core(),true),shape);
                    var p=beds.get(Long.numberOfTrailingZeros(till));
                    if (!approach(l,a,p)) return;
                    int tool=checkHoes(l,a,Long.lowestOneBit(till));
                    useTool(l,a,p,tool);
                    if (!kind(l.getBlockState(p),"farmland"))
                        throw new IllegalStateException("Проверьте мотыгу и почву");
                    till&=till-1;
                    status="Осталось вспахать · "+Long.bitCount(till);
                    return;
                }
                // A scheme authorises only tilling. Even after reload it never enters the excavation path.
                stop();
                if (s.crop()==null && s.pending()==0) {
                    ready=true;
                    status="Готово · "+s.summary();
                }
                return;
            }
            // The whole map selection waits for harvest. No walking, cutting or replacing a neighbour's layer.
            if (s.crop()!=null || s.pending()>0) { stop(); return; }
            var plan=s.plan();
            for (var p:beds) {
                if (!l.isEmptyBlock(p.above())) {
                    if (approach(l,a,p,p.above()) && !l.destroyBlock(p.above(),true,a.npc()))
                        throw new IllegalStateException("Невозможно снять землю");
                    return;
                }
                if (l.isEmptyBlock(p)) {
                    if (approach(l,a,p)) replace(l,a,p,WaterPlan.Layer.SOIL);
                    return;
                }
            }
            if (plan.water() || outlet!=null && fresh(l,outlet) && l.isEmptyBlock(outlet.above()) && lid(chest)>=0) {
                if (!approach(l,a,outlet)) return;
                var target=plan.water()?outlet:outlet.above();
                if (!l.getEntities(null,new AABB(target)).isEmpty()) throw new IllegalStateException("Водозабор занят");
                if (plan.water()) {
                    useTool(l,a,outlet.below(),channel(chest));
                    if (!kind(l.getBlockState(outlet),"rock/aqueduct")) throw new IllegalStateException("Проверьте канал");
                } else {
                    int cover=lid(chest);
                    if (!l.setBlockAndUpdate(target,material(chest.getItem(cover))))
                        throw new IllegalStateException("Закройте водозабор плитой");
                    chest.removeItem(cover,1);
                    chest.setChanged();
                }
                return;
            }
            for (int i=0;i<beds.size();i++) {
                var wanted=plan.layers().get(i);
                if (wanted==s.cells().get(i).current()) continue;
                var p=beds.get(i);
                if (approach(l,a,p)) replace(l,a,p.below(),wanted);
                return;
            }
            for (var p:beds) if (!kind(l.getBlockState(p),"farmland")) {
                int tool=slot(chest,stack -> !stack.isEmpty() && stack.canPerformAction(ItemAbilities.HOE_TILL));
                if (tool<0) throw new IllegalStateException("Нужна мотыга");
                if (!approach(l,a,p)) return;
                useTool(l,a,p,tool);
                if (!kind(l.getBlockState(p),"farmland")) throw new IllegalStateException("Проверьте мотыгу и почву");
                return;
            }
            stop();
            ready=true;
            status="Готово · "+s.summary();
        }

        private static BlockHitResult hit(BlockPos p) {
            return new BlockHitResult(Vec3.atCenterOf(p).add(0,.5,0),Direction.UP,p,false);
        }

        // Test the same sequence of work slots we will consume. Simulation never removes a tool.
        private int checkHoes(ServerLevel l,FieldAccess a,long positions) {
            var chest=a.chest();
            var tools=hoeSlots(chest,Long.bitCount(positions));
            int nextTool=0;
            var actor=FieldWork.adapter(l,a,plot);
            if (actor==null) throw new IllegalStateException("Нет доступа для вспашки");
            for (long bits=positions;bits!=0;bits&=bits-1) {
                var p=beds.get(Long.numberOfTrailingZeros(bits));
                if (!l.mayInteract(actor,p) || !l.mayInteract(actor,p.above()) || !tillable(l,p))
                    throw new IllegalArgumentException("Нет доступа для вспашки · "+p.toShortString());
                var ctx=new UseOnContext(l,actor,InteractionHand.MAIN_HAND,chest.getItem(tools[nextTool++]).copy(),hit(p));
                var next=l.getBlockState(p).getToolModifiedState(ctx,ItemAbilities.HOE_TILL,true);
                if (next==null || !kind(next,"farmland"))
                    throw new IllegalArgumentException("Эта мотыга не вспашет землю · "+p.toShortString());
            }
            return tools[0];
        }

        private void useTool(ServerLevel l,FieldAccess a,BlockPos p,int tool) {
            var chest=a.chest();
            var actor=FieldWork.adapter(l,a,plot.at(p));
            if (actor==null) throw new IllegalStateException("Нет доступа для вспашки");
            actor.setItemInHand(InteractionHand.MAIN_HAND,chest.removeItem(tool,1));
            try {
                actor.getMainHandItem().useOn(new UseOnContext(actor,InteractionHand.MAIN_HAND,hit(p)));
            } finally {
                chest.setItem(tool,actor.getMainHandItem());
                actor.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                chest.setChanged();
            }
        }

        private void replace(ServerLevel l,FieldAccess a,BlockPos p,WaterPlan.Layer wanted) {
            var chest=a.chest();
            int i=slot(chest,stack -> supply(material(stack)) && layer(material(stack))==wanted);
            if (i<0) throw new IllegalStateException("Закончился грунт");
            var old=l.getBlockState(p);
            if (old.isAir() && !l.getEntities(null,new AABB(p)).isEmpty())
                throw new IllegalStateException("Место отсыпки занято");
            if (!l.setBlockAndUpdate(p,material(chest.getItem(i)))) throw new IllegalStateException("Замена невозможна");
            chest.removeItem(i,1);
            chest.setChanged();
            if (!old.isAir()) net.minecraft.world.level.block.Block.dropResources(old,l,p);
        }
    }

    public static String plan(ServerPlayer owner,BlockPos core,UUID farmer,BlockPos first,BlockPos end,
                              int min,int max,BlockPos outlet,boolean apply) {
        return plan(owner,core,farmer,first,end.immutable(),min,max,outlet,apply,null,0);
    }

    /** Map selection keeps paths, the pipe and any other non-farmland cells out of the title. */
    public static String plan(ServerPlayer owner,BlockPos core,UUID farmer,List<BlockPos> beds,
                              int min,int max,BlockPos outlet,boolean apply) {
        return plan(owner,core,farmer,beds,min,max,outlet,apply,0);
    }

    static String plan(ServerPlayer owner,BlockPos core,UUID farmer,List<BlockPos> beds,
                       int min,int max,BlockPos outlet,boolean apply,int layout) {
        if (beds.isEmpty()) throw new IllegalArgumentException("В зоне подачи нет грядок");
        return plan(owner,core,farmer,beds.getFirst(),null,min,max,outlet,apply,beds,layout);
    }

    private static String plan(ServerPlayer owner,BlockPos core,UUID farmer,BlockPos first,BlockPos end,
                               int min,int max,BlockPos outlet,boolean apply,List<BlockPos> selected,int layout) {
        var l=owner.serverLevel();
        var data=book(l);
        data.mutable();
        var t=SettlementService.context(owner,core,true).town();
        var person=t.independent(farmer);
        if (person==null || !t.owner().equals(owner.getUUID())) throw new IllegalArgumentException("Нужен свой фермер");
        var p=new Plot(UUID.randomUUID(),t.id(),t.owner(),farmer,core.immutable(),BlockPos.of(person.work()),first.immutable(),false);
        var site=new Site(p,end,min,max,outlet==null?null:outlet.immutable(),selected,layout);
        var a=site.access(owner);
        if (selected!=null && (outlet!=null && !l.getBlockState(outlet).is(Frontier.IRRIGATION_VALVE.get())
                || layout==0 && site.beds.stream().anyMatch(pos->!kind(l.getBlockState(pos),"farmland"))))
            throw new IllegalArgumentException("Проверьте грядки и вентиль");
        // A shared bed or outlet revises one instruction. Disjoint fields retain independent orders.
        var matches=data.sites.values().stream().filter(s->!Collections.disjoint(s.area,site.area)).toList();
        var previous=matches.isEmpty()?null:matches.getFirst();
        if (data.stepping || site.occupied(l) || data.sites.size()>=1024 && previous==null
                || matches.size()>1 || previous!=null && !previous.plot.farmer().equals(farmer))
            throw new IllegalArgumentException("Участок занят. Проверьте пересечение полей и точку подачи");
        var others=data.sites.values().stream().filter(o->o!=previous && o.plot.farmer().equals(farmer))
                .map(o->o.beds).toList();
        var load=FieldCapacity.quote(a.chest(),others,site.beds);
        load.requireCare();
        var land=Territory.get(l);
        land.field(t.id(),t.owner(),farmer,site.beds,outlet,false);
        var s=survey(l,a.chest(),site.beds,min,max,outlet,selected!=null,layout!=0);
        site.till=s.till();
        if (site.till!=0) site.checkHoes(l,a,site.till);
        if (apply) {
            if (previous!=null && land.field(t.id(),t.owner(),farmer,previous.beds,previous.outlet,false)==null)
                throw new IllegalStateException("Сначала сверьте прежнее поручение по уходу");
            land.field(t.id(),t.owner(),farmer,site.beds,outlet,true);
            if (previous!=null) {
                data.sites.remove(previous.plot.order());
                previous.stop();
            }
            data.sites.put(p.order(),site);
            data.changed();
        }
        return s.summary()+" · "+load.summary();
    }

    record Watering(SettlementService.Context context,UUID care,UUID field,UUID inlet,List<BlockPos> doses,Map<BlockPos,FieldCrop> plants) {}

    static Watering watering(ServerPlayer owner,BlockPos outlet,FieldCrop crop,boolean automatic) {
        var level=owner.serverLevel();
        var data=book(level);
        data.mutable();
        var sites=data.sites.values().stream().filter(s->outlet.equals(s.outlet)
                && owner.getUUID().equals(s.plot.owner())).toList();
        if (data.stepping || sites.size()!=1)
            throw new IllegalArgumentException("Назначьте эту точку водозабором ровно одного своего поля");
        var s=sites.getFirst();
        var land=Territory.get(level);
        var p=land.at(outlet);
        if (!level.hasChunkAt(s.plot.core()) || !owner.position().closerThan(net.minecraft.world.phys.Vec3.atCenterOf(s.plot.core()),64))
            throw new IllegalArgumentException("Для полива подойдите ближе к фактории");
        s.access(owner);
        if (s.layout!=0 && s.beds.stream().anyMatch(pos->!kind(level.getBlockState(pos),"farmland")))
            throw new IllegalArgumentException("Для полива дождитесь вспашки всех грядок");
        var ctx=SettlementService.context(owner,s.plot.core(),true);
        var field=land.field(s.plot.town(),s.plot.owner(),s.plot.farmer(),s.beds,outlet,false);
        if (p==null || p.kind()!=Territory.Kind.WATER || p.state()!=Territory.State.ACTIVE
                || !p.town().equals(ctx.town().id()) || !p.owner().equals(owner.getUUID())
                || !p.town().equals(s.plot.town()) || field==null)
            throw new IllegalArgumentException("Проверьте границы поля и водозабора");
        var doses=new ArrayList<BlockPos>();
        var plants=new LinkedHashMap<BlockPos,FieldCrop>();
        IrrigationForecast.assess(level,s.beds,outlet,s.min,s.max,crop,doses,plants,automatic);
        return new Watering(ctx,s.plot.order(),field,p.id(),List.copyOf(doses),Map.copyOf(plants));
    }

    private Site find(UUID farmer,BlockPos at) {
        var matches=sites.values().stream().filter(s->s.plot.farmer().equals(farmer)
                && (at==null || Territory.columns(s.beds).contains(at))).toList();
        if (matches.size()>1) throw new IllegalArgumentException("Выберите конкретную грядку в книге");
        return matches.isEmpty()?null:matches.getFirst();
    }

    static String forecast(ServerPlayer owner,BlockPos core,UUID farmer,FieldCrop crop) {
        return forecast(owner,core,farmer,crop,null);
    }

    static String forecast(ServerPlayer owner,BlockPos core,UUID farmer,FieldCrop crop,BlockPos at) {
        var level=owner.serverLevel();
        var data=book(level);
        data.mutable();
        var site=data.find(farmer,at);
        if (data.stepping || site==null || !site.plot.owner().equals(owner.getUUID()) || !site.plot.core().equals(core))
            throw new IllegalArgumentException("Нет такого поручения");
        site.access(owner);
        if (Territory.get(level).field(site.plot.town(),owner.getUUID(),farmer,site.beds,site.outlet,false)==null)
            throw new IllegalArgumentException("Сначала сверьте участок");
        var text=IrrigationForecast.describe(level,site.beds,site.outlet,site.min,site.max,crop);
        if (level.getBlockEntity(site.outlet) instanceof IrrigationValve valve)
            text+="\n"+valve.status(owner,site.plot.order());
        return text;
    }

    public static String status(ServerPlayer owner,BlockPos core,UUID farmer,boolean cancel) {
        return status(owner,core,farmer,cancel,null,null);
    }

    static String status(ServerPlayer owner,BlockPos core,UUID farmer,boolean cancel,BlockPos at,UUID expected) {
        var data=book(owner.serverLevel());
        data.mutable();
        var site=data.find(farmer,at);
        if (data.stepping || site==null || !site.plot.owner().equals(owner.getUUID()) || !site.plot.core().equals(core))
            throw new IllegalArgumentException("Нет такого поручения");
        if (cancel) {
            if (expected!=null && !expected.equals(site.plot.order()) || site.occupied(owner.serverLevel()))
                throw new IllegalArgumentException("Сначала завершите посев и сбор или проверьте поручение");
            data.sites.remove(site.plot.order());
            site.stop();
            data.changed();
            return "Обслуживание прекращено";
        }
        String bounds=site.plot.order()+" · "+site.min+"–"+site.max+"% · ";
        if (!site.ready) return bounds+site.status;
        site.access(owner);
        int low=100,high=0;
        for (var p:site.beds) {
            try {
                var cell=FieldCrop.measure(owner.serverLevel(),p);
                if (cell==null) return bounds+"Нужна пашня "+p.toShortString();
                if (!WaterPlan.within(cell.hydration(),site.min,site.max))
                    return bounds+"Вне границ "+p.toShortString()+" · "+cell.hydration()+"%";
                low=Math.min(low,cell.hydration());
                high=Math.max(high,cell.hydration());
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                throw new IllegalStateException("Нет данных TFC",incompatible);
            }
        }
        return bounds+"Готово · "+site.beds.size()+" из "+site.beds.size()+" · "+low+"–"+high+"%";
    }

    static boolean grain(ServerLevel level,UUID farmer,BlockPos pos) {
        var data=book(level);
        return !data.quarantined() && data.sites.values().stream().anyMatch(s->s.plot.farmer().equals(farmer)
                && FieldLayout.grain(s.layout) && s.beds.contains(pos));
    }

    static CropOutlook.Water forecastWater(ServerLevel level,ServerPlayer owner,Plot plot) {
        var data=book(level);
        if (!data.quarantined()) for (var s:data.sites.values()) {
            if (s.outlet!=null && s.plot.farmer().equals(plot.farmer()) && s.plot.town().equals(plot.town())
                    && s.beds.contains(plot.soil()) && IrrigationForecast.reaches(s.outlet,plot.soil())
                    && level.hasChunkAt(s.outlet) && level.getBlockEntity(s.outlet) instanceof IrrigationValve valve
                    && valve.supplied(owner,s.plot,plot.soil()))
                return new CropOutlook.Water(s.min,s.max);
        }
        return null;
    }

    static boolean allows(ServerLevel level,UUID farmer,BlockPos pos,int moisture) {
        var data=book(level);
        if (data.quarantined()) return false;
        return data.sites.values().stream().noneMatch(s->s.plot.farmer().equals(farmer)
                && s.beds.contains(pos) && !WaterPlan.within(moisture,s.min,s.max));
    }

    static boolean blocks(ServerLevel l,UUID farmer,java.util.function.Predicate<BlockPos> inArea) {
        var data=book(l);
        return data.quarantined() || data.sites.values().stream().anyMatch(s->
                s.plot.farmer().equals(farmer) ? s.walk!=null || !s.ready && s.area.stream().anyMatch(inArea)
                        : s.area.stream().anyMatch(inArea));
    }

    static void visitSites(ServerLevel l,java.util.function.Consumer<LandReview.Site> visitor) {
        var data=book(l);
        data.mutable();
        for (var s:data.sites.values()) visitor.accept(new LandReview.Site(s.plot,s.beds,s.outlet,s.layout));
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l) || l.getGameTime()%20!=0) return;
        var data=book(l);
        if (data.quarantined() || data.stepping || data.sites.isEmpty()) return;
        int n=data.sites.size();
        var s=data.sites.values().stream().skip(Math.floorMod(l.getGameTime()/20,n)).findFirst().orElseThrow();
        // The valve is independent of excavation. A growing crop prevents digging, not irrigation.
        // Visit just one site per second, even with many loaded towns. Never ticket an absent chunk.
        if (s.outlet!=null && l.hasChunkAt(s.outlet) && l.getBlockEntity(s.outlet) instanceof IrrigationValve valve)
            valve.service(l,s.plot);
        if (s.ready && Math.floorMod(l.getGameTime()/20/n,60)!=0) return;
        var owner=l.players().stream().filter(o->s.plot.owner().equals(o.getUUID())).findFirst().orElse(null);
        if (owner==null || s.occupied(l)) { s.stop(); return; }
        if (s.ready && s.beds.stream().anyMatch(p -> !l.hasChunkAt(p) || !l.isEmptyBlock(p.above()))) return;
        // A farmer can tend many sites, but only one movement goal may own the NPC.
        if (data.sites.values().stream().anyMatch(other->other!=s && other.walk!=null
                && other.plot.farmer().equals(s.plot.farmer()))) return;
        boolean before=s.ready;
        long remaining=s.till;
        data.stepping=true;
        try {
            s.ready=false;
            s.advance(owner);
        } catch (RuntimeException | LinkageError ex) {
            s.stop();
            s.ready=false;
            s.status=ex.getMessage()==null?"Проверьте доступ и состояние участка":ex.getMessage();
        } finally {
            if (s.ready!=before || s.till!=remaining) data.changed();
            data.stepping=false;
        }
    }

    @Override CompoundTag encode(CompoundTag root) {
        var rows=new ListTag();
        for (var site:sites.values()) {
            var p=site.plot;
            var r=new CompoundTag();
            r.putUUID("Order",p.order()); r.putUUID("Farmer",p.farmer());
            r.putUUID("Owner",p.owner()); r.putUUID("Town",p.town());
            r.putLong("Core",p.core().asLong()); r.putLong("Work",p.work().asLong());
            r.putLong("First",p.soil().asLong());
            if (site.layout!=0) r.putInt("Layout",site.layout);
            if (site.till!=0) r.putLong("Till",site.till);
            if (site.end!=null) r.putLong("End",site.end.asLong());
            else r.putLongArray("Beds",site.beds.stream().mapToLong(BlockPos::asLong).toArray());
            if (site.outlet!=null) r.putLong("Outlet",site.outlet.asLong());
            else if (site.end==null) r.putBoolean("Dry",true);
            r.putInt("Min",site.min); r.putInt("Max",site.max); r.putBoolean("Ready",site.ready);
            rows.add(r);
        }
        root.put("Sites",rows);
        return root;
    }

    static Earthworks load(CompoundTag root) {
        var data=new Earthworks();
        try {
            header(root);
            for (var entry:rows(root,"Sites",1024)) {
                var r=(CompoundTag)entry;
                var p=new Plot(r.getUUID("Order"),r.getUUID("Town"),r.getUUID("Owner"),r.getUUID("Farmer"),
                        BlockPos.of(number(r,"Core")),BlockPos.of(number(r,"Work")),BlockPos.of(number(r,"First")),false);
                if (!r.contains("Min",3) || !r.contains("Max",3) || !r.contains("Ready",1))
                    throw new IllegalArgumentException("Missing bounds");
                if (r.contains("Beds")==r.contains("End")) throw new IllegalArgumentException("Ambiguous plot");
                if (r.contains("Dry")!= (r.contains("Beds") && !r.contains("Outlet"))
                        || r.contains("Dry") && (!r.contains("Dry",1) || r.getByte("Dry")!=1))
                    throw new IllegalArgumentException("Ambiguous outlet");
                if (r.contains("Layout") && (!r.contains("Layout",3) || r.getInt("Layout")==0))
                    throw new IllegalArgumentException("Invalid layout");
                var points=r.getLongArray("Beds");
                if (points.length>WaterPlan.LIMIT) throw new IllegalArgumentException("Too many beds");
                var s=new Site(p,r.contains("End")?BlockPos.of(number(r,"End")):null,r.getInt("Min"),r.getInt("Max"),
                        r.contains("Outlet")?BlockPos.of(number(r,"Outlet")):null,
                        r.contains("Beds")?Arrays.stream(points).mapToObj(BlockPos::of).toList():null,r.getInt("Layout"));
                s.ready=r.getBoolean("Ready");
                if (r.contains("Till")) {
                    s.till=number(r,"Till");
                    if (s.layout==0 || s.ready || s.till==0 || s.till>>>s.beds.size()!=0)
                        throw new IllegalArgumentException("Invalid tilling permission");
                }
                int assigned=s.beds.size();
                for (var other:data.sites.values()) if (other.plot.farmer().equals(p.farmer())) {
                    if (!other.plot.work().equals(p.work()) || !other.plot.town().equals(p.town())
                            || !other.plot.core().equals(p.core()) || !other.plot.owner().equals(p.owner()))
                        throw new IllegalArgumentException("Inconsistent farmer");
                    assigned+=other.beds.size();
                }
                if (assigned>FarmPlan.MAX_PLOTS || data.sites.values().stream().anyMatch(o -> !Collections.disjoint(o.area,s.area))
                        || data.sites.putIfAbsent(p.order(),s)!=null) throw new IllegalArgumentException("Duplicate site");
            }
        } catch (RuntimeException bad) { data.quarantine(root,bad); }
        return data;
    }
}
