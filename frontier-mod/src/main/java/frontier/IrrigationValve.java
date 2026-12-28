package frontier;

import java.util.ArrayList;
import java.util.List;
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
    private record Quote(UUID actor,FieldCrop crop,Direction side,NetworkLedger.Grant grant,long revision,
                         List<BlockPos> beds,int before) {}
    private record Dose(BlockEntity soil,CompoundTag stamp) {}
    private Quote preview;
    private long expires;
    private boolean running;
    public IrrigationValve(BlockPos pos,BlockState state) {
        super(Frontier.IRRIGATION_VALVE_BE.get(),pos,state);
    }
    @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider registry) {
        super.saveAdditional(tag,registry);
        tag.put("Water",intake.save(registry));
    }
    @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider registry) {
        super.loadAdditional(tag,registry);
        intake.load(registry,tag.getCompound("Water"));
        preview=null;
    }

    String use(ServerPlayer actor,FieldCrop crop) {
        if (running) return "Идёт полив";
        running=true;
        var previous=preview;
        preview=null;
        try {
            var l=actor.serverLevel();
            var pos=getBlockPos();
            require(l==level && !isRemoved() && l.getBlockEntity(pos)==this && actor.isAlive()
                    && actor.mayBuild() && !actor.isSpectator() && actor.canInteractWithBlock(pos,1),
                    "Подойдите к вентилю своего поля");
            var plan=Earthworks.watering(actor,pos,crop);
            if (plan.doses().isEmpty()) return "Нет грядок, которым сейчас поможет полив. Расход 0 мБ";
            var side=getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
            var ctx=plan.context();
            var network=StorageNetworks.Network.resolve(ctx,pos.relative(side));
            var ledger=NetworkLedger.get(l);
            var grant=network==null?null:network.active(ctx,ledger);
            require(grant!=null && (grant.block().equals("create:fluid_tank") || grant.block().startsWith("better_fluids:")),
                    "Проверьте бак за вентилем и разрешение в книге");
            var quote=new Quote(actor.getUUID(),crop,side,grant,ledger.revision(),plan.doses(),intake.amount());
            int cost=plan.doses().size()*FieldMoisture.DOSE;
            int missing=Math.max(0,cost-intake.amount());
            require(missing==0 || intake.simulate(l,pos,side,missing)==missing,
                    "Проверьте подачу пресной воды. Нужно из бака "+missing+" мБ");
            if (!quote.equals(previous) || l.getGameTime()>=expires) {
                preview=quote;
                expires=l.getGameTime()+300;
                return "Грядок к поливу "+plan.doses().size()+" · расход "+cost+" мБ · из бака "+missing
                        +" мБ. Повторите с теми же семенами в течение 15 секунд";
            }
            var apply=new ArrayList<Dose>();
            long tick=FieldMoisture.now();
            for (var bed:plan.doses()) {
                var soil=l.getBlockEntity(bed);
                require(soil!=null && !soil.isRemoved(),"Проверьте грядки");
                apply.add(new Dose(soil,FieldMoisture.prepare(soil,tick)));
            }
            if (missing>0) {
                int got=intake.receive(l,pos,side,missing);
                if (got>0) setChanged();
                require(got==missing,"Подача прервалась. В вентиле сохранено "+intake.amount()+" мБ");
            }
            require(!isRemoved() && l.getBlockEntity(pos)==this && ledger.revision()==quote.revision()
                    && apply.stream().allMatch(d->!d.soil.isRemoved() && l.getBlockEntity(d.soil.getBlockPos())==d.soil),
                    "Грядки или разрешение изменились");
            require(intake.spend(cost),"Проверьте запас вентиля");
            setChanged();
            for (var d:apply) {
                d.soil.getPersistentData().put(FieldMoisture.KEY,d.stamp);
                d.soil.setChanged();
            }
            for (var bed:plan.doses()) l.sendParticles(ParticleTypes.SPLASH,bed.getX()+0.5,bed.getY()+1.1,
                    bed.getZ()+0.5,6,0.28,0.1,0.28,0.03);
            l.playSound(null,pos,SoundEvents.BUCKET_EMPTY,SoundSource.BLOCKS,0.7f,1.2f);
            return "Полито грядок "+apply.size()+" · расход "+cost+" мБ · до шести часов по календарю TFC";
        } catch (IllegalArgumentException|IllegalStateException bad) {
            return bad.getMessage()==null?"Проверьте поле и бак":bad.getMessage();
        } catch (ReflectiveOperationException|LinkageError incompatible) {
            return "Нет доступа к календарю TFC";
        } finally { running=false; }
    }
}
