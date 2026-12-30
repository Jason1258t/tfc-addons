package frontier.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import frontier.PostalHitch;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Saddleable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Leave Astikor's occupancy, passenger and pull_animals checks intact. Never change Easy NPC. */
@Pseudo
@Mixin(targets="com.jusipat.astikorcartsredux.entity.AbstractDrawnEntity",remap=false)
abstract class PostalHitchMixin {
    @Shadow private UUID pullingUUID;

    @WrapOperation(method="canPull",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/entity/Saddleable;isSaddleable()Z"))
    private boolean frontier$postal(Saddleable puller,Operation<Boolean> original) {
        return original.call(puller) || PostalHitch.permits((Entity)(Object)this,(Entity)puller,pullingUUID);
    }
}
