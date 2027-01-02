package ie.extras.mixin;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import ie.extras.basin.LiquidHeatEvidence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Exact CLF3.0.0 ABI only. The single shrink instruction is reached after a successful burn, not on reject/cap. */
@Mixin(targets = "com.forsteri.createliquidfuel.core.BurnerStomachHandler", remap = false)
public abstract class ClfConsumptionMixin {
    @Inject(method = "tick(Lcom/simibubi/create/foundation/blockEntity/SmartBlockEntity;)V",
            at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/fluids/FluidStack;shrink(I)V", shift = At.Shift.AFTER),
            require = 1, allow = 1)
    private static void ieExtras$afterActualLiquidConsumption(SmartBlockEntity burner, CallbackInfo ci) {
        if (burner instanceof LiquidHeatEvidence evidence) evidence.ieExtras$liquidFuelConsumed();
    }
}
