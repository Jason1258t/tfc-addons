package tfc.destroy.extras.compat.glass.mixin;

import com.simibubi.create.content.kinetics.belt.behaviour.TransportedItemStackHandlerBehaviour;
import com.simibubi.create.content.kinetics.fan.AirCurrent;
import com.simibubi.create.content.kinetics.fan.processing.FanProcessingType;
import java.util.List;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import petrolpark.mc.destroy.content.processing.glassblowing.BlowpipeBlockEntity;

// В Destroy 0.4.6-eligibbs есть GlassblowingBehaviour, но нет вызова tickAir из Create.
@Mixin(value = AirCurrent.class, remap = false)
abstract class BlowpipeAirCurrentMixin {
    @Shadow protected List<Pair<TransportedItemStackHandlerBehaviour, FanProcessingType>> affectedItemHandlers;

    @Inject(method = "tickAffectedHandlers", at = @At("TAIL"))
    private void destroyExtras$blowGlass(CallbackInfo ci) {
        var current = (AirCurrent) (Object) this;
        if (!current.pushing || current.source.getAirCurrentWorld().isClientSide()) return;
        for (var pair : affectedItemHandlers) {
            if (pair.getKey() instanceof BlowpipeBlockEntity.GlassblowingBehaviour pipe) {
                pipe.tickAir(current, pair.getRight());
            }
        }
    }
}
