package tfc.destroy.extras.fluids;

import com.simibubi.create.content.fluids.VirtualFluid;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredRegister;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;

/** Внешний идентификатор для маршрутизации. Реальное содержимое всегда проверяем независимо от него. */
public enum ProcessGas {
    NITROGEN(() -> DestroyMolecules.NITROGEN, 0xFF779AD5),
    OXYGEN(() -> DestroyMolecules.OXYGEN, 0xFF5FD5CF),
    HYDROGEN(() -> DestroyMolecules.HYDROGEN, 0xFFE0EEFC),
    CHLORINE(() -> DestroyMolecules.CHLORINE, 0xFFADCB4E),
    HYDROGEN_CHLORIDE(() -> DestroyMolecules.HYDROCHLORIC_ACID, 0xFFE7D37B);

    private final Supplier<LegacySpecies> species;
    public final int tint;
    private Supplier<VirtualFluid> source, flowing;
    private Supplier<FluidType> type;

    ProcessGas(Supplier<LegacySpecies> species, int tint) {
        this.species = species;
        this.tint = tint;
    }
    public LegacySpecies molecule() { return species.get(); }
    public FluidType type() { return type.get(); }
    public Fluid fluid() { return source.get(); }
    private BaseFlowingFluid.Properties properties() {
        return new BaseFlowingFluid.Properties(type, source, flowing);
    }
    static void register(DeferredRegister<FluidType> types, DeferredRegister<Fluid> fluids) {
        for (var gas : values()) {
            String id = gas.name().toLowerCase(Locale.ROOT);
            gas.type = types.register(id, () -> new FluidType(FluidType.Properties.create()
                .descriptionId("fluid.destroy_extras." + id).density(-1).viscosity(100)));
            gas.source = fluids.register(id, () -> VirtualFluid.createSource(gas.properties()));
            gas.flowing = fluids.register("flowing_" + id, () -> VirtualFluid.createFlowing(gas.properties()));
        }
    }

    public boolean named(FluidStack f) { return f.is(source.get()) || f.is(flowing.get()); }

    public boolean matches(FluidStack f) {
        if (f.isEmpty() || !(named(f) || DestroyFluids.isMixture(f))) return false;
        var tag = f.get(DestroyDataComponents.MIXTURE);
        // Нормализация в баке не должна поглотить невыданные результаты реакции.
        if (tag == null || (tag.contains("Results")
            && (!(tag.get("Results") instanceof ListTag results) || !results.isEmpty()))) return false;
        var list = tag.getList("Contents", Tag.TAG_COMPOUND);
        if (list.size() != 1) return false;
        var part = list.getCompound(0);
        float c = part.getFloat("Concentration");
        float t = tag.contains("Temperature") ? tag.getFloat("Temperature") : 298.15F;
        return molecule().getFullID().equals(part.getString("Molecule"))
            && Float.isFinite(c) && c > 0 && Float.isFinite(t) && t > molecule().getBoilingPoint()
            && (!part.contains("Gaseous") || part.getFloat("Gaseous") == 1F);
    }
    public static ProcessGas detect(FluidStack f) {
        for (var gas : values()) if (gas.matches(f)) return gas;
        return null;
    }
    public static FluidStack convert(FluidStack f, Fluid target) {
        FluidStack result = new FluidStack(target, f.getAmount());
        result.applyComponents(f.getComponentsPatch());
        return result;
    }
    public FluidStack fromAir(LegacyMixture air) {
        int amount = switch (this) {
            case NITROGEN -> 781;
            case OXYGEN -> 219;
            default -> throw new IllegalStateException("Not an air fraction");
        };
        float concentration = air.getConcentrationOf(molecule()) * 1000F / amount;
        if (!(concentration > 0) || !Float.isFinite(concentration)) return FluidStack.EMPTY;
        var fraction = new LegacyMixture().addMolecule(molecule(), concentration).setTemperature(air.getTemperature());
        return convert(MixtureFluid.of(amount, fraction), fluid());
    }
}
