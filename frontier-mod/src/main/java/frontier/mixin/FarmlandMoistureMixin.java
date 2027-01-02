package frontier.mixin;

import frontier.FieldMoisture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="net.dries007.tfc.common.blocks.soil.FarmlandBlock",remap=false)
abstract class FarmlandMoistureMixin {
    @Shadow public static int getInstantRainHydration(Level level,BlockPos pos,long tick) {
        throw new AssertionError();
    }

    @Inject(method="getInstantHydration(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;J)I",
            at=@At("RETURN"),cancellable=true,require=1)
    private static void frontier$water(Level level,BlockPos soil,long tick,CallbackInfoReturnable<Integer> result) {
        if (level instanceof ServerLevel server && FieldMoisture.sample(server,soil,tick))
            result.setReturnValue(FieldMoisture.irrigated(server,soil,
                    getInstantRainHydration(level,soil,tick),result.getReturnValueI()));
    }
}
