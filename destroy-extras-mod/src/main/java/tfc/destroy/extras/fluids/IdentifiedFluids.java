package tfc.destroy.extras.fluids;

import com.simibubi.create.content.fluids.VirtualFluid;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import petrolpark.mc.destroy.DestroyFluids;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingChemistry;

/** Идентификатор меняется, фактический состав, температура и прочие компоненты остаются побитно прежними. */
public final class IdentifiedFluids {
    private static final DeferredRegister<FluidType> TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, DestroyExtras.MOD_ID);
    private static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create(Registries.FLUID, DestroyExtras.MOD_ID);
    public static final DeferredHolder<FluidType, FluidType> ETCHANT_TYPE = TYPES.register("etching_solution",
        () -> new FluidType(FluidType.Properties.create().descriptionId("fluid.destroy_extras.etching_solution")));
    public static final DeferredHolder<Fluid, VirtualFluid> ETCHANT = FLUIDS.register("etching_solution",
        () -> VirtualFluid.createSource(properties()));
    public static final DeferredHolder<Fluid, VirtualFluid> FLOWING_ETCHANT = FLUIDS.register("flowing_etching_solution",
        () -> VirtualFluid.createFlowing(properties()));
    /** Минимум действующего рецепта L1: 2 × 3 моль Cu / 250 мБ. */
    public static final float MINIMUM_FERRIC_CONCENTRATION = 0.024F;

    private IdentifiedFluids() {}
    private static BaseFlowingFluid.Properties properties() {
        return new BaseFlowingFluid.Properties(ETCHANT_TYPE, ETCHANT, FLOWING_ETCHANT);
    }
    public static void register(IEventBus bus) { ProcessGas.register(TYPES, FLUIDS); TYPES.register(bus); FLUIDS.register(bus); }
    public static boolean recognises(FluidStack stack) {
        return DestroyFluids.isMixture(stack)
            && (ProcessGas.detect(stack) != null || EtchingChemistry.canEtch(stack.copyWithAmount(250), 250, 3.0F));
    }
    public static FluidStack identify(FluidStack stack) {
        if (!recognises(stack)) return stack.copy();
        ProcessGas gas = ProcessGas.detect(stack);
        return ProcessGas.convert(stack, gas == null ? ETCHANT.get() : gas.fluid());
    }
    /** Явный возврат к Destroy для проверки рецепта: без синтеза, разбавления или восстановления Fe(III). */
    public static FluidStack asMixture(FluidStack stack) {
        for (var gas : ProcessGas.values()) {
            if (gas.named(stack)) return gas.matches(stack)
                ? ProcessGas.convert(stack, DestroyFluids.MIXTURE.get().getSource()) : FluidStack.EMPTY;
        }
        if (!stack.is(ETCHANT.get()) && !stack.is(FLOWING_ETCHANT.get())) return stack;
        FluidStack result = new FluidStack(DestroyFluids.MIXTURE.get().getSource(), stack.getAmount());
        result.applyComponents(stack.getComponentsPatch());
        return result;
    }
}
