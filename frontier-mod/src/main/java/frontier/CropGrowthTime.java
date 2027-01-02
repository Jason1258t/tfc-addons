package frontier;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

/** Calendar days to biological maturity under suitable conditions. No growth ticks or random draws. */
final class CropGrowthTime {
    // CropHelpers.growthTickStep, TFC 4.2.9. Only the base rate draws uniform [0.9,1.1].
    static final float BASE = 1.7361111E-6F, CONSUMPTION = 3.4722223E-6F, BONUS = 0.5F, EXPIRY = 2F;
    private static final String[] ELEMENT = {"N","P","K"};
    private static final String[] TYPE = {"NITROGEN","PHOSPHOROUS","POTASSIUM"};
    private static final ResourceLocation FRUIT = ResourceLocation.parse("tfc:pumpkin");
    private static final TagKey<Block> GROUND = TagKey.create(Registries.BLOCK,ResourceLocation.parse("tfc:spreading_fruit_grows_on"));

    private CropGrowthTime() {}

    static int days(ServerLevel level, BlockPos soil, FieldCrop crop, float growth) {
        return forecast(level,soil,crop,growth,false);
    }

    /** Conservative budget for healthy but stalled plants. Lethal weather is a separate, immediate test. */
    static int idleTicks(ServerLevel level, BlockPos soil, FieldCrop crop) {
        return forecast(level,soil,crop,0,true);
    }

    private static int forecast(ServerLevel level, BlockPos soil, FieldCrop crop, float growth, boolean idle) {
        if (level == null || soil == null || crop == null || !(growth >= 0 && growth <= 1)) return -1;
        try {
            var chunk = level.getChunkSource().getChunkNow(soil.getX() >> 4,soil.getZ() >> 4);
            if (chunk == null) return -1;
            var farm = chunk.getBlockEntity(soil,LevelChunk.EntityCreationType.CHECK);
            var farmland = tfc("common.blockentities.IFarmland");
            if (!farmland.isInstance(farm) || farm.isRemoved()) return -1;
            var plant = soil.above();
            var block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:crop/" + crop.id)).orElseThrow();
            var state = chunk.getBlockState(plant);
            var current = chunk.getBlockEntity(plant,LevelChunk.EntityCreationType.CHECK);
            if (state.is(block)) {
                if (!tfc("common.blockentities.CropBlockEntity").isInstance(current) || current.isRemoved()
                        || !idle && crop == FieldCrop.TOMATO && !FieldCrop.tomatoTop(level,plant)) return -1;
            } else if (growth != 0 || !state.isAir() || current != null
                    || !idle && crop == FieldCrop.TOMATO && !chunk.getBlockState(plant.above()).isAir()) return -1;
            if (!idle && crop == FieldCrop.PUMPKIN && !canBearFruit(level,plant,growth)) return -1;
            if (growth == 1) return 0;

            var type = tfc("common.blockentities.FarmlandBlockEntity$NutrientType");
            var read = farmland.getMethod("getNutrient",type);
            var source = tfc("common.blocks.crop.CropBlock");
            float[] need = new float[3], stock = new float[3], absorbed = new float[3];
            for (int i = 0; i < 3; i++) {
                need[i] = (float)source.getMethod("get" + ELEMENT[i] + "ForGrowth").invoke(block);
                stock[i] = (float)read.invoke(farm,type.getField(TYPE[i]).get(null));
                if (current != null) absorbed[i] = (float)DairyTfc.read(current,"get" + ELEMENT[i] + "Absorbed");
            }
            var clock = tfc("util.calendar.Calendars").getField("SERVER").get(null);
            var data = (CompoundTag)DairyTfc.read(clock,"write");
            if (!data.contains("calendarTickRate",CompoundTag.TAG_FLOAT)) return -1;
            float rate = data.getFloat("calendarTickRate");
            if (rate == 0) rate = resumedRate(setting("COMMON","defaultCalendarDayLength").intValue());
            float modifier = setting("SERVER","cropGrowthModifier").floatValue();
            if (idle) {
                float expiry = current == null ? 0 : (float)DairyTfc.read(current,"getExpiry");
                float expiryModifier = setting("SERVER","cropExpiryModifier").floatValue();
                return budget(expiry,modifier,expiryModifier,rate,need,stock,absorbed);
            }
            return estimate(growth,modifier,rate,1f,need,stock,absorbed);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    private static Class<?> tfc(String name) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc." + name);
    }

    private static Number setting(String section,String name) throws ReflectiveOperationException {
        var config = tfc("config.TFCConfig").getField(section).get(null);
        return (Number)((Supplier<?>)config.getClass().getField(name).get(config)).get();
    }

    // Frozen worlds have no advancing calendar. Estimate at the world's configured day length on resume.
    static float resumedRate(int minutes) { return minutes > 0 ? 20f / minutes : -1; }

    private static boolean canBearFruit(ServerLevel level, BlockPos plant, float growth) {
        boolean space = false;
        int fruits = 0;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var side = plant.relative(direction);
            var chunk = level.getChunkSource().getChunkNow(side.getX() >> 4,side.getZ() >> 4);
            if (chunk == null) return false;
            var state = chunk.getBlockState(side);
            if (FRUIT.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) fruits++;
            if (state.canBeReplaced() && chunk.getBlockState(side.below()).is(GROUND)) space = true;
        }
        // Three neighbors cap further growth at 0.9. A stem already at 1 can still attempt placement.
        return space && (fruits < 3 || growth == 1);
    }

    static int estimate(float growth, float modifier, float rate, float speed,
                        float[] need, float[] stock, float[] absorbed) {
        if (!(growth >= 0 && growth <= 1) || !(speed >= 0.9f && speed <= 1.1f)
                || !Float.isFinite(rate) || rate <= 0 || !Float.isFinite(modifier) || modifier <= 0) return -1;
        if (growth == 1) return 0;
        long ticks = ticksTo(1.0 - growth,modifier,speed,need,stock,absorbed);
        if (ticks <= 0) return -1;
        // Calendar.getFixedCalendarTicksFromTick truncates the fractional calendar tick.
        long elapsed = (long)(ticks * (double)rate);
        long days = Math.max(1,Math.ceilDiv(elapsed,24000L));
        return days <= Integer.MAX_VALUE ? (int)days : -1;
    }

    static int budget(float expiry, float modifier, float expiryModifier, float rate,
                      float[] need, float[] stock, float[] absorbed) {
        if (!(expiry >= 0 && expiry <= EXPIRY) || !Float.isFinite(expiryModifier) || expiryModifier <= 0
                || !Float.isFinite(rate) || rate <= 0 || !Float.isFinite(modifier) || modifier <= 0) return -1;
        if (expiry == EXPIRY) return 0;
        // TFC stores normalized expiry. When growth stalls the full delta, including uptake,
        // goes to expiry. Put every remaining nutrient into this pause and use the fastest roll.
        double remaining = (EXPIRY - (double)expiry) * expiryModifier / modifier;
        long ticks = ticksTo(remaining,modifier,1.1f,need,stock,absorbed);
        if (ticks <= 0) return -1;
        // Stop before the lethal tick, round down. Never extend the interval on int overflow.
        return (int)Math.min(Integer.MAX_VALUE,(ticks - 1) * (double)rate);
    }

    private static long ticksTo(double target, float modifier, float speed,
                                float[] need, float[] stock, float[] absorbed) {
        double total = 0;
        for (int i = 0; i < 3; i++) {
            if (!Float.isFinite(need[i]) || !(stock[i] >= 0 && stock[i] <= 1)
                    || !(absorbed[i] >= 0 && absorbed[i] <= 1)) return -1;
            total += Math.max(0,need[i]);
        }
        if (total == 0) return -1;

        // Cumulative uptake is linear until the soil or plant limit is reached.
        // Negative requirements return nutrients to the soil and never accelerate this crop.
        double base = (double)BASE * speed / modifier;
        double upper = Math.ceil(target / base);
        if (upper >= Long.MAX_VALUE) return -1;
        long lo = 0, hi = (long)upper;
        while (lo + 1 < hi) {
            long ticks = lo + (hi - lo) / 2;
            double used = 0;
            for (int i = 0; i < 3; i++) {
                double cap = Math.min(stock[i],Math.max(0,need[i] - absorbed[i]));
                if (cap > 0) used += Math.min(cap,(double)CONSUMPTION * ticks * need[i]);
            }
            if (base * ticks + BONUS * used / total >= target) hi = ticks;
            else lo = ticks;
        }
        return hi;
    }
}
