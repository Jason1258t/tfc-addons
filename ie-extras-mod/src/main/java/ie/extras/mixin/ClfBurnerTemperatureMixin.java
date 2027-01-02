package ie.extras.mixin;

import com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlockEntity;
import ie.extras.basin.LiquidHeatEvidence;
import ie.extras.basin.LiquidHeatProvenance;
import net.chauvedev.woodencog.utils.CogUtil;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * WoodenCog's getTemperature uses Create's internal getHeatLevel, ignoring CLF's visible heat state.
 * Restore only proven CLF heat, never alter Create burn state or fuel logic. Optional exact ABI via plugin.
 */
@Mixin(value = BlazeBurnerBlockEntity.class, remap = false, priority = 1100)
public abstract class ClfBurnerTemperatureMixin implements LiquidHeatEvidence {
    @Unique private static final String IE_EXTRAS_CLF_HEAT = "ieExtrasClfHeat";
    @Unique private final LiquidHeatProvenance ieExtras$liquidHeat = new LiquidHeatProvenance();

    @Unique private BlazeBurnerBlockEntity ieExtras$burner() { return (BlazeBurnerBlockEntity)(Object)this; }
    @Unique private boolean ieExtras$liquidOnly() {
        BlazeBurnerBlockEntity burner = ieExtras$burner();
        return !burner.isCreative() && burner.getActiveFuel() == BlazeBurnerBlockEntity.FuelType.NONE;
    }
    @Unique private int ieExtras$observedMode() {
        return switch (ieExtras$burner().getHeatLevelFromBlock()) {
            case FADING -> LiquidHeatProvenance.NORMAL;
            case SEETHING -> LiquidHeatProvenance.SUPER;
            default -> LiquidHeatProvenance.NONE;
        };
    }
    @Override public void ieExtras$liquidFuelConsumed() {
        BlazeBurnerBlockEntity burner = ieExtras$burner();
        if (burner.getLevel() == null || burner.getLevel().isClientSide()) return;
        int observed = ieExtras$observedMode();
        int before = ieExtras$liquidHeat.markedMode();
        if (ieExtras$liquidHeat.consumed(observed, burner.getRemainingBurnTime(), ieExtras$liquidOnly())) {
            // Mode changes are synchronized once (not every tick). Ordinary remaining burn uses Create's storage.
            if (before != ieExtras$liquidHeat.markedMode()) burner.notifyUpdate();
            else burner.setChanged();
        }
    }

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void ieExtras$pruneStaleHeat(CallbackInfo ci) {
        BlazeBurnerBlockEntity burner = ieExtras$burner();
        if (burner.getLevel() == null || burner.getLevel().isClientSide()) return;
        if (ieExtras$liquidHeat.tickStart(ieExtras$observedMode(), burner.getRemainingBurnTime(), ieExtras$liquidOnly()))
            burner.notifyUpdate();
    }

    @Inject(method = "tryUpdateFuel", at = @At("RETURN"))
    private void ieExtras$pruneAfterFuelChange(net.minecraft.world.item.ItemStack input, boolean force, boolean simulate,
                                                CallbackInfoReturnable<Boolean> ci) {
        if (!simulate) ieExtras$invalidateHeat();
    }

    @Inject(method = "applyCreativeFuel", at = @At("RETURN"))
    private void ieExtras$pruneCreative(CallbackInfo ci) { ieExtras$invalidateHeat(); }

    @Unique private void ieExtras$invalidateHeat() {
        BlazeBurnerBlockEntity burner = ieExtras$burner();
        if (burner.getLevel() == null || burner.getLevel().isClientSide()) return;
        if (ieExtras$liquidHeat.invalidateIfNeeded(ieExtras$observedMode(), burner.getRemainingBurnTime(), ieExtras$liquidOnly()))
            burner.notifyUpdate();
    }

    /** Method added by exact WoodenCog version, same optional injection pattern as BasinBlockEntityMixin. */
    @Inject(method = "getTemperature()F", at = @At("RETURN"), cancellable = true, require = 1, allow = 1)
    private void ieExtras$temperatureFromProvenLiquidFuel(CallbackInfoReturnable<Float> cir) {
        int mode = ieExtras$liquidHeat.validHeat(ieExtras$observedMode(), ieExtras$burner().getRemainingBurnTime(), ieExtras$liquidOnly());
        if (mode == LiquidHeatProvenance.NORMAL) cir.setReturnValue(CogUtil.heatLevelToTemp(HeatLevel.FADING));
        else if (mode == LiquidHeatProvenance.SUPER) cir.setReturnValue(CogUtil.heatLevelToTemp(HeatLevel.SEETHING));
    }

    @Inject(method = "write", at = @At("TAIL"))
    private void ieExtras$writeLiquidHeat(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket, CallbackInfo ci) {
        var saved = ieExtras$liquidHeat.save(ieExtras$observedMode(), ieExtras$burner().getRemainingBurnTime(), ieExtras$liquidOnly());
        if (saved != null) {
            CompoundTag data = new CompoundTag();
            data.putInt("v", saved.schema());
            data.putInt("mode", saved.mode());
            data.putInt("remaining", saved.remaining());
            tag.put(IE_EXTRAS_CLF_HEAT, data);
        } else tag.remove(IE_EXTRAS_CLF_HEAT);
    }
    @Inject(method = "read", at = @At("TAIL"))
    private void ieExtras$readLiquidHeat(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket, CallbackInfo ci) {
        LiquidHeatProvenance.Saved saved = null;
        if (tag.contains(IE_EXTRAS_CLF_HEAT, Tag.TAG_COMPOUND)) {
            CompoundTag data = tag.getCompound(IE_EXTRAS_CLF_HEAT);
            if (data.contains("v", Tag.TAG_INT) && data.contains("mode", Tag.TAG_INT) && data.contains("remaining", Tag.TAG_INT))
                saved = new LiquidHeatProvenance.Saved(data.getInt("v"), data.getInt("mode"), data.getInt("remaining"));
        }
        ieExtras$liquidHeat.restore(saved, ieExtras$observedMode(), ieExtras$burner().getRemainingBurnTime(), ieExtras$liquidOnly());
    }
}
