package frontier.mixin;

import frontier.PostalHitch;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Astikor 1.2.4 rejects non-saddleable NPCs before consulting the hand cart policy.
 * Only delegate an authorised player's cart. Leave canBePulledBy and setPulling intact. */
@Pseudo
@Mixin(targets="com.jusipat.astikorcartsredux.entity.AbstractDrawnEntity",remap=false)
abstract class PostalHitchMixin {
    @Shadow private UUID pullingUUID;

    @Inject(method="canPull(Lnet/minecraft/world/entity/Entity;)Z",at=@At("RETURN"),cancellable=true,require=1)
    private void frontier$postal(Entity puller,CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() && PostalHitch.permits((Entity)(Object)this,puller,pullingUUID))
            result.setReturnValue(true);
    }
}
