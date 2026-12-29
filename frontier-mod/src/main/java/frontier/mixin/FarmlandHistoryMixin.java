package frontier.mixin;

import frontier.FieldMoisture;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** TFC 4.2.9 TFCBlockEntity skips both NeoForgeData hooks. Persist only our paid intervals. */
@Pseudo
@Mixin(targets="net.dries007.tfc.common.blockentities.FarmlandBlockEntity",remap=false)
abstract class FarmlandHistoryMixin {
    @Inject(method="saveAdditional",at=@At("TAIL"),require=1)
    private void frontier$saveWater(CompoundTag tag,HolderLookup.Provider lookup,CallbackInfo callback) {
        FieldMoisture.writeHistory(((BlockEntity)(Object)this).getPersistentData(),tag);
    }

    @Inject(method="loadAdditional",at=@At("TAIL"),require=1)
    private void frontier$loadWater(CompoundTag tag,HolderLookup.Provider lookup,CallbackInfo callback) {
        FieldMoisture.readHistory(tag,((BlockEntity)(Object)this).getPersistentData());
    }
}
