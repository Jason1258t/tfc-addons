package frontier;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import static frontier.Territory.require;

/** The player selects a crop with its seed. A second use confirms the same eligible beds and source. */
public final class IrrigationValve extends BlockEntity {
    private final IrrigationIntake intake=new IrrigationIntake(1000);
    private record Quote(UUID actor,FieldCrop crop,Direction side,BlockPos tail,NetworkLedger.Grant grant,long revision,
                         List<BlockPos> beds,Map<BlockPos,FieldCrop> plants,int before,UUID care,UUID field,UUID inlet,UUID dedication) {
        Quote balance(int amount) {
            return new Quote(actor,crop,side,tail,grant,revision,beds,plants,amount,care,field,inlet,dedication);
        }
        int cost() {return beds.size()*FieldMoisture.DOSE;}
        int missing() {return Math.max(0,cost()-before);}
    }
    private IrrigationOrder order;
    private WeakReference<BlockEntity> observed=new WeakReference<>(null);
    private long stopUntil;
    private int lastCost;
    private String progress="Ожидается проверка поля";
    private record Dose(BlockEntity soil,CompoundTag stamp) {}
    private Quote preview;
    // An empty tank still allows a standing order, but it never offers a manual withdrawal.
    private boolean manualOffered;
    private long expires;
    private boolean running;
    public IrrigationValve(BlockPos pos,BlockState state) {
        super(Frontier.IRRIGATION_VALVE_BE.get(),pos,state);
    }
    @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider registry) {
        super.saveAdditional(tag,registry);
        tag.put("Water",intake.save(registry));
        if (order!=null) {
            tag.put("IrrigationOrder",order.save());
            tag.putInt("LastCost",lastCost);
        }
    }
    @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider registry) {
        super.loadAdditional(tag,registry);
        intake.load(registry,tag.getCompound("Water"));
        order=IrrigationOrder.read(tag.getCompound("IrrigationOrder"),getBlockPos());
        lastCost=order==null?0:Math.clamp(tag.getInt("LastCost"),0,WaterPlan.LIMIT*FieldMoisture.DOSE);
        progress="Ожидается проверка поля";
        preview=null;
        observed.clear();
        stopUntil=0;
    }


    String status(ServerPlayer actor,UUID care) {
        if (order==null || !order.owner().equals(actor.getUUID())) return "Автополив выключен";
        String note=order.care().equals(care)?progress:"Уход изменился. Остановите прежнее поручение у вентиля";
        String mode=order.beforeSowing()?"до посева · "+order.crop().label:"по культурам на грядках";
        return "Автополив · "+mode+" · "+note+" · последняя подача "+lastCost+" мБ";
    }

    // A conditional forecast only. Never invoke quote(), close the pre-sowing window or drain the tank.
    boolean supplied(ServerPlayer owner,FieldAccess.Plot care,BlockPos soil) {
        if (order==null || running || owner==null || owner.level()!=level || isRemoved()
                || !order.care().equals(care.order()) || !order.owner().equals(owner.getUUID())) return false;
        try {
            var ctx=SettlementService.context(owner,care.core(),true);
            var land=Territory.get(ctx.level());
            var field=land.at(soil);
            var inlet=land.at(getBlockPos());
            if (field==null || inlet==null || field.state()!=Territory.State.ACTIVE || inlet.state()!=Territory.State.ACTIVE)
                return false;
            var tail=tail(ctx);
            var source=tail.relative(side());
            var port=level.getBlockEntity(source);
            var permit=StorageNetworks.irrigation(ctx,source);
            int missing=Math.max(0,FieldMoisture.DOSE-intake.amount());
            return order.pipes()==getBlockPos().distManhattan(tail) && port!=null && !port.isRemoved()
                    && order.matches(owner.getUUID(),care.order(),field.id(),inlet.id(),side(),permit.id(),port.getPersistentData())
                    && (missing==0 || intake.simulate(ctx.level(),tail,side(),missing)==missing);
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    Direction side() {
        return getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
    }

    // A valve can still be mounted on the tank. Otherwise walk back along a straight
    // line, checking every section before looking up any fluid capability.
    BlockPos tail(SettlementService.Context ctx) {
        var l=ctx.level();
        var axis=side().getAxis();
        var tail=getBlockPos();
        for (int length=0; ; length++) {
            var next=tail.relative(side());
            require(l.getChunkSource().getChunkNow(next.getX()>>4,next.getZ()>>4)!=null,
                    "Участок трубы или бак не загружен");
            var state=l.getBlockState(next);
            if (!state.is(Frontier.IRRIGATION_PIPE.get())) return tail;
            require(length<IrrigationOrder.MAX_PIPES,"До бака должно быть не больше 16 секций трубы");
            require(state.getValue(BlockStateProperties.HORIZONTAL_AXIS)==axis,
                    "Разверните трубу вдоль линии у "+next.toShortString());
            require(StorageNetworks.permitted(ctx,next),"Нет доступа к трубе у "+next.toShortString());
            tail=next;
        }
    }

    private Quote quote(ServerPlayer actor,FieldCrop crop,boolean automatic) {
        var l=actor.serverLevel();
        var pos=getBlockPos();
        require(l==level && !isRemoved() && l.hasChunkAt(pos) && l.getBlockEntity(pos)==this
                && actor.isAlive() && actor.mayBuild() && !actor.isSpectator()
                && (automatic || actor.canInteractWithBlock(pos,1)),"Подойдите к вентилю своего поля");
        var plan=Earthworks.watering(actor,pos,crop,automatic);
        // Observe planting even while the supply is disconnected. Harvest must not
        // reopen the pre-sowing window when the original supply returns.
        if (automatic && order.beforeSowing() && !plan.plants().isEmpty()) {
            order=order.plantedOnly();
            setChanged();
        }
        var ctx=plan.context();
        var tail=tail(ctx);
        var source=tail.relative(side());
        var network=StorageNetworks.Network.resolve(ctx,source);
        var ledger=NetworkLedger.get(l);
        var grant=network==null?null:network.active(ctx,ledger);
        require(grant!=null && (grant.block().equals("create:fluid_tank") || grant.block().startsWith("better_fluids:")),
                "Проверьте линию до бака, соединение у "+source.toShortString()+" и разрешение в книге");
        var assignment=StorageNetworks.irrigation(ctx,network,ledger);
        if (automatic) {
            require(assignment.id()!=null,assignment.reason());
            var port=l.getBlockEntity(source);
            require(order!=null && order.pipes()==pos.distManhattan(tail) && port!=null && !port.isRemoved() && order.matches(actor.getUUID(),plan.care(),
                    plan.field(),plan.inlet(),side(),assignment.id(),port.getPersistentData()),
                    "Бак или поле изменились. Остановите полив и дайте новое поручение");
        }
        var beds=automatic?order.eligible(plan.doses(),plan.plants().keySet()):plan.doses();
        return new Quote(actor.getUUID(),crop,side(),tail,grant,ledger.revision(),beds,plan.plants(),intake.amount(),
                plan.care(),plan.field(),plan.inlet(),assignment.id());
    }

    private static String problem(Throwable bad) {
        return bad.getMessage()==null?"Проверьте поле и бак":bad.getMessage();
    }

    String use(ServerPlayer actor,FieldCrop crop) {
        if (running) return "Идёт полив";
        running=true;
        var previous=preview;
        preview=null;
        stopUntil=0;
        try {
            var l=actor.serverLevel();
            var q=quote(actor,crop,false);
            var port=l.getBlockEntity(q.tail().relative(q.side()));
            boolean available=q.missing()==0 || intake.simulate(l,q.tail(),q.side(),q.missing())==q.missing();
            if (manualOffered && q.equals(previous) && observed.get()==port && l.getGameTime()<expires && !q.beds().isEmpty() && available)
                return water(actor,q,false);
            preview=q;
            manualOffered=available && !q.beds().isEmpty();
            observed=new WeakReference<>(port);
            expires=l.getGameTime()+300;
            String manual=q.beds().isEmpty()?"Разовая подача не нужна · 0 мБ"
                    :!available?"Для разовой подачи нужно из бака "+q.missing()+" мБ"
                    :"Разовая подача · грядок "+q.beds().size()+" · расход "+q.cost()+" мБ · из бака "+q.missing()
                    +" мБ. Повторите семенами для разовой подачи";
            manual+=" · бак "+q.tail().relative(q.side()).toShortString()+" · секций трубы "+getBlockPos().distManhattan(q.tail());
            if (order!=null) return manual+". "+status(actor,q.care())+". Для остановки нажмите дважды пустой рукой";
            if (q.dedication()==null) return manual+". Для автополива выделите бак в книге";
            return manual+". Пустой рукой за 15 секунд — поручить фермеру автополив. "
                    +(q.plants().isEmpty()?"До посева одна подача под "+crop.accusative+". ":"")
                    +"Фермер подаёт по "+FieldMoisture.DOSE+" мБ на нуждающуюся грядку с морковью, капустой, ячменём, томатом или тыквой. "
                    +"При смене культуры полив подстроится";
        } catch (IllegalArgumentException|IllegalStateException bad) {
            return problem(bad);
        } catch (ReflectiveOperationException|LinkageError incompatible) {
            return "Нет доступа к календарю TFC";
        } finally { running=false; }
    }

    String emptyHand(ServerPlayer actor) {
        if (running) return "Идёт полив";
        var l=actor.serverLevel();
        var pos=getBlockPos();
        if (l!=level || isRemoved() || !actor.isAlive() || !actor.mayBuild() || actor.isSpectator()
                || !actor.canInteractWithBlock(pos,1) || !l.mayInteract(actor,pos)) return null;
        var q=preview;
        preview=null;
        if (order!=null) {
            if (!actor.getUUID().equals(order.owner())) return "Остановить автополив может только владелец поручения";
            if (l.getGameTime()<stopUntil) {
                order=null;
                stopUntil=0;
                setChanged();
                return "Автополив остановлен. Уход за полем сохранён";
            }
            stopUntil=l.getGameTime()+300;
            return status(actor,order.care())+". Ещё раз пустой рукой за 15 секунд — остановить";
        }
        if (q==null || l.getGameTime()>=expires || !q.actor().equals(actor.getUUID())) return null;
        running=true;
        try {
            require(q.dedication()!=null,"Сначала выделите отдельный бак для полива в книге");
            require(q.equals(quote(actor,q.crop(),false)),"Снова проверьте поле и бак с семенами");
            var port=l.getBlockEntity(q.tail().relative(q.side()));
            require(port!=null && port==observed.get() && !port.isRemoved(),"Проверьте подключение бака");
            var data=port.getPersistentData();
            if (!data.hasUUID(IrrigationOrder.PORT_KEY)) {
                data.putUUID(IrrigationOrder.PORT_KEY,UUID.randomUUID());
                port.setChanged();
            }
            order=new IrrigationOrder(q.actor(),q.care(),q.field(),q.inlet(),q.crop(),q.side(),q.dedication(),
                    data.getUUID(IrrigationOrder.PORT_KEY),pos,pos.distManhattan(q.tail()),q.plants().isEmpty());
            lastCost=0;
            progress="Ожидается проверка поля";
            setChanged();
            return "Фермеру поручен автополив по фактическим посевам. Остановить — дважды пустой рукой";
        } catch (IllegalArgumentException|IllegalStateException bad) {
            return problem(bad);
        } finally { running=false; }
    }

    void service(ServerLevel l,FieldAccess.Plot plot) {
        if (order==null || running) return;
        if (!order.care().equals(plot.order()) || !order.owner().equals(plot.owner())) {
            progress="Уход изменился. Обновите поручение";
            return;
        }
        var owner=l.players().stream().filter(o->order.owner().equals(o.getUUID())).findFirst().orElse(null);
        if (owner==null) {progress="Нужен владелец у фактории"; return;}
        running=true;
        try {
            var q=quote(owner,order.crop(),true);
            if (q.beds().isEmpty()) {
                progress=q.plants().isEmpty() && !order.beforeSowing()?"Ждём посева · пустую пашню не поливаем"
                        :"Сейчас вода не улучшит условия";
                return;
            }
            require(q.missing()==0 || intake.simulate(l,q.tail(),q.side(),q.missing())==q.missing(),
                    "Проверьте запас пресной воды · нужно из бака "+q.missing()+" мБ");
            water(owner,q,true);
            order=order.plantedOnly();
            lastCost=q.cost();
            if (q.plants().isEmpty()) progress="Предпосевная подача выполнена";
            else {
                var report=new StringBuilder("Полито");
                for (var crop:FieldCrop.values()) {
                    long count=q.beds().stream().filter(p->q.plants().get(p)==crop).count();
                    if (count>0) report.append(" · ").append(crop.label).append(" ").append(count);
                }
                progress=report.toString();
            }
            setChanged();
        } catch (IllegalArgumentException|IllegalStateException bad) {
            progress=problem(bad);
        } catch (ReflectiveOperationException|LinkageError incompatible) {
            progress="Нет доступа к календарю TFC";
        } catch (RuntimeException failure) {
            String message="Сбой подачи. Проверьте подключение бака";
            if (!message.equals(progress))
                org.slf4j.LoggerFactory.getLogger(IrrigationValve.class).warn("Valve at {}", getBlockPos(), failure);
            progress=message;
        } finally {running=false;}
    }

    private String water(ServerPlayer actor,Quote quote,boolean automatic) throws ReflectiveOperationException {
        var l=actor.serverLevel();
        var pos=getBlockPos();
        var side=quote.side();
        var ledger=NetworkLedger.get(l);
        int cost=quote.cost(), missing=quote.missing();
        var apply=new ArrayList<Dose>();
        long tick=FieldMoisture.now();
        for (var bed:quote.beds()) {
            var soil=l.getBlockEntity(bed);
            require(soil!=null && !soil.isRemoved(),"Проверьте грядки");
            apply.add(new Dose(soil,FieldMoisture.prepare(soil,tick)));
        }
        if (missing>0) {
            int got=intake.receive(l,quote.tail(),side,missing);
            if (got>0) setChanged();
            require(got==missing,"Подача прервалась. В вентиле сохранено "+intake.amount()+" мБ");
        }
        require(!isRemoved() && l.getBlockEntity(pos)==this && ledger.revision()==quote.revision()
                && apply.stream().allMatch(d->!d.soil.isRemoved() && l.getBlockEntity(d.soil.getBlockPos())==d.soil),
                "Грядки или разрешение изменились");
        // A capability callback can change the world. In that case retain the received water
        // in the valve, without crediting a dose or accepting a different source.
        require(quote.balance(intake.amount()).equals(quote(actor,quote.crop(),automatic)),"Условия полива изменились");
        require(intake.spend(cost),"Проверьте запас вентиля");
        setChanged();
        for (var d:apply) {
            d.soil.getPersistentData().put(FieldMoisture.KEY,d.stamp);
            d.soil.setChanged();
        }
        for (var bed:quote.beds()) l.sendParticles(ParticleTypes.SPLASH,bed.getX()+0.5,bed.getY()+1.1,
                bed.getZ()+0.5,6,0.28,0.1,0.28,0.03);
        l.playSound(null,pos,SoundEvents.BUCKET_EMPTY,SoundSource.BLOCKS,0.7f,1.2f);
        return "Полито грядок "+apply.size()+" · расход "+cost+" мБ · до шести часов по календарю TFC";
    }
}
