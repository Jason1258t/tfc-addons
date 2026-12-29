package frontier;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Compare the existing field with one active water point, without placing fluid or spending stock. */
final class IrrigationForecast {
    private IrrigationForecast() {}

    static boolean reaches(BlockPos source,BlockPos bed) {
        long drop=(long)bed.getY()-source.getY();
        long distance=Math.max(Math.abs((long)bed.getX()-source.getX()),Math.abs((long)bed.getZ()-source.getZ()));
        return (drop==0 || drop==1) && distance+2*drop<=4;
    }

    enum Change { READY, BENEFIT, HARM, UNSUITABLE, OUTSIDE }
    static Change classify(boolean reached,boolean before,boolean after) {
        if (!reached) return Change.OUTSIDE;
        if (before) return after?Change.READY:Change.HARM;
        return after?Change.BENEFIT:Change.UNSUITABLE;
    }

    static String describe(ServerLevel level,List<BlockPos> beds,BlockPos outlet,int min,int max,FieldCrop crop) {
        return assess(level,beds,outlet,min,max,crop,null,null,false);
    }

    // The seed identifies a one-off watering or the pre-sowing forecast. A standing
    // order always follows the physical crop, independently on each occupied bed.
    static FieldCrop target(FieldCrop seed,FieldCrop planted,boolean automatic) {
        if (planted==null) return seed;
        return automatic || planted==seed ? planted : null;
    }

    private static FieldCrop planted(ServerLevel level,BlockPos bed) throws ReflectiveOperationException {
        var pos=bed.above();
        if (level.isEmptyBlock(pos)) return null;
        for (var candidate:FieldCrop.values()) if (candidate.stage(level,pos)!=null) return candidate;
        throw new IllegalArgumentException("Проверьте культуру на грядке "+bed.toShortString());
    }

    static String assess(ServerLevel level,List<BlockPos> beds,BlockPos outlet,int min,int max,FieldCrop crop,
                         List<BlockPos> doses,Map<BlockPos,FieldCrop> plants,boolean automatic) {
        if (outlet==null) throw new IllegalArgumentException("Для сравнения нужна отмеченная точка подачи воды");
        int[] counts=new int[Change.values().length];
        BlockPos risk=null;
        try {
            var farm=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock");
            var rain=farm.getMethod("getInstantRainHydration",Level.class,BlockPos.class);
            var wet=farm.getMethod("isSourceBlockPresent",Level.class,BlockPos.class);
            long now=FieldMoisture.now();
            for (var p:beds) {
                if (!reaches(outlet,p)) { counts[Change.OUTSIDE.ordinal()]++; continue; }
                var actual=plants==null?null:planted(level,p);
                if (actual!=null) plants.put(p,actual);
                var target=target(crop,actual,automatic);
                var w=FieldCrop.measure(level,p);
                if (w==null || !level.getFluidState(p.above()).isEmpty())
                    throw new IllegalArgumentException("Нужна незатопленная пашня "+p.toShortString());
                if (target==null) continue;
                var layer=FieldGround.layer(level.getBlockState(p.below()));
                boolean supplied=(boolean)wet.invoke(null,level,p) || FieldMoisture.paid(level,p,now);
                var cell=new WaterPlan.Cell((int)rain.invoke(null,level,p),layer,supplied,true,false);
                if (cell.actual()!=w.hydration()) throw new IllegalStateException("Изменилась модель TFC");
                int fed=cell.moisture(layer,true);
                boolean before=WaterPlan.within(w.hydration(),min,max) && target.suitable(level,p,w);
                boolean after=WaterPlan.within(fed,min,max)
                        && target.suitable(level,p,new FieldCrop.Weather(fed,w.temperature()));
                var change=classify(true,before,after);
                counts[change.ordinal()]++;
                if (doses!=null && change==Change.BENEFIT) doses.add(p);
                if (change==Change.HARM && risk==null) risk=p;
            }
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            throw new IllegalStateException("Нет данных TFC для прогноза",incompatible);
        }
        int helped=counts[Change.BENEFIT.ordinal()];
        String advice=risk!=null?"Не включать всю линию · риск на "+risk.toShortString()
                :helped==0?"Подача не улучшит условия":"Дополнительно пригодных грядок · "+helped;
        return "Прогноз для "+(crop==FieldCrop.CABBAGE?"капусты":"моркови")+" · "+outlet.toShortString()
                +" · "+advice+" · уже пригодны и сохранятся "+counts[Change.READY.ordinal()]
                +" · выиграют "+helped+" · пострадают "+counts[Change.HARM.ordinal()]
                +" · останутся непригодны "+counts[Change.UNSUITABLE.ordinal()]
                +" · вне зоны "+counts[Change.OUTSIDE.ordinal()]+" · без расхода воды";
    }
}
