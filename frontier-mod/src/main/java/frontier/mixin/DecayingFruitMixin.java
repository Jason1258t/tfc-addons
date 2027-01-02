package frontier.mixin;

import frontier.PumpkinFruit;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="net.dries007.tfc.common.blockentities.DecayingBlockEntity",remap=false)
abstract class DecayingFruitMixin {
    @Inject(method="<init>",at=@At("RETURN"),require=1)
    private void frontier$created(CallbackInfo ci) {
        PumpkinFruit.constructed((BlockEntity)(Object)this);
    }

    @Inject(method="setStack",at=@At("HEAD"),require=1)
    private void frontier$forget(CallbackInfo ci) {
        PumpkinFruit.invalidate((BlockEntity)(Object)this);
    }
}
