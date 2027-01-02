package frontier.mixin;

import frontier.VisitorHold;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
abstract class VisitorUnloadMixin {
    @Shadow @Final private EntityPersistentStorage<?> permanentStorage;

    @Inject(method="processChunkUnload",at=@At("RETURN"),require=1)
    private void frontier$release(long chunk,CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && permanentStorage instanceof VisitorHold.Lifetime lifetime)
            lifetime.frontier$unloaded(chunk);
    }
}
