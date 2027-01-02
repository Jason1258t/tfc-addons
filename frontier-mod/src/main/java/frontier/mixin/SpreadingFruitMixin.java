package frontier.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import frontier.PumpkinFruit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="net.dries007.tfc.common.blocks.crop.SpreadingCropBlock",remap=false)
abstract class SpreadingFruitMixin {
    @WrapOperation(method="postGrowthTick",require=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/Level;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private boolean frontier$observe(Level level, BlockPos target, BlockState fruit, Operation<Boolean> original,
                                     Level world, BlockPos stem, BlockState state, @Coerce Object crop,
                                     @Share("birth") LocalRef<PumpkinFruit.Birth> pending) {
        var birth = level == world ? PumpkinFruit.begin(level,stem,crop,target,fruit) : null;
        if (birth == null) return original.call(level,target,fruit);
        try {
            boolean placed = original.call(level,target,fruit);
            if (placed) pending.set(birth);
            return placed;
        } finally {
            birth.end();
        }
    }

    @Inject(method="postGrowthTick",require=1,at=@At(value="INVOKE",shift=At.Shift.AFTER,
            target="Lnet/dries007/tfc/common/blockentities/DecayingBlockEntity;setStack(Lnet/minecraft/world/item/ItemStack;)V"))
    private void frontier$confirm(CallbackInfo ci,@Share("birth") LocalRef<PumpkinFruit.Birth> pending) {
        if (pending.get() != null) pending.get().confirm();
    }
}
