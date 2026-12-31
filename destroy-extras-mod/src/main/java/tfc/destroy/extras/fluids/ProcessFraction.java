package tfc.destroy.extras.fluids;

import com.simibubi.create.content.fluids.VirtualFluid;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredRegister;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;

/** ID для фильтров. Состояние вещества, концентрации и температура остаются в компоненте Destroy. */
public enum ProcessFraction {
    PROCESS_WATER(() -> DestroyMolecules.WATER, 0xFF72BDE8),
    ETHANOL(() -> DestroyMolecules.ETHANOL, 0xFFB2E5E3),
    METHANOL(() -> DestroyMolecules.METHANOL, 0xFF97C6D9),
    ACETONE(() -> DestroyMolecules.ACETONE, 0xFFD8CCEF),
    BENZENE(() -> DestroyMolecules.BENZENE, 0xFFF4E4AC),
    TOLUENE(() -> DestroyMolecules.TOLUENE, 0xFFEAC486),
    ISOPROPANOL(() -> DestroyMolecules.ISOPROPANOL, 0xFFAAC9E2),
    GLYCEROL(() -> DestroyMolecules.GLYCEROL, 0xFFE4E2D9),
    ACETIC_ACID(() -> DestroyMolecules.ACETIC_ACID, 0xFFDBE69C),
    CHLOROFORM(() -> DestroyMolecules.CHLOROFORM, 0xFFB4CBAA),
    FRACTION(() -> null, 0xFF9EA7AB);

    private final Supplier<LegacySpecies> species;
    public final int tint;
    private Supplier<VirtualFluid> source, flowing;
    private Supplier<FluidType> type;

    ProcessFraction(Supplier<LegacySpecies> species, int tint) {
        this.species = species;
        this.tint = tint;
    }

    /** Для общей фракции нет единственной заданной молекулы. */
    public LegacySpecies molecule() { return species.get(); }
    public FluidType type() { return type.get(); }
    public Fluid fluid() { return source.get(); }
    boolean named(FluidStack stack) { return stack.is(source.get()) || stack.is(flowing.get()); }

    private BaseFlowingFluid.Properties properties() {
        return new BaseFlowingFluid.Properties(type, source, flowing);
    }

    static void register(DeferredRegister<FluidType> types, DeferredRegister<Fluid> fluids) {
        for (var entry : values()) {
            String id = entry.name().toLowerCase(Locale.ROOT);
            entry.type = types.register(id, () -> new FluidType(FluidType.Properties.create()
                .descriptionId("fluid.destroy_extras." + id)) {
                @Override public Component getDescription(FluidStack stack) {
                    var composition = read(stack);
                    return composition == null ? super.getDescription(stack)
                        : composition.describe(super.getDescription(stack), entry == FRACTION);
                }
                @Override public int getTemperature(FluidStack stack) {
                    var data = stack.get(DestroyDataComponents.MIXTURE);
                    return data != null && data.contains("Temperature", Tag.TAG_ANY_NUMERIC)
                        ? Math.round(data.getFloat("Temperature")) : 298;
                }
            });
            entry.source = fluids.register(id, () -> VirtualFluid.createSource(entry.properties()));
            entry.flowing = fluids.register("flowing_" + id, () -> VirtualFluid.createFlowing(entry.properties()));
        }
    }

    public record Part(LegacySpecies species, float concentration, float gas) {
        Component phase() {
            if (gas == 0) return Component.translatable("fluid.destroy_extras.phase.liquid");
            if (gas == 1) return Component.translatable("fluid.destroy_extras.phase.gas");
            return Component.translatable("fluid.destroy_extras.phase.partial", Float.toString(gas * 100));
        }
    }

    public record Composition(float temperature, List<Part> parts) {
        ProcessFraction pure() {
            if (parts.size() == 1)
                for (var entry : values()) if (entry.molecule() == parts.getFirst().species()) return entry;
            return null;
        }
        boolean containsLiquid(LegacySpecies species) {
            return parts.stream().anyMatch(p -> p.species() == species && p.gas() == 0);
        }
        Component describe(Component name, boolean includeSpecies) {
            var result = name.copy().append(" (" + temperature + " K)");
            for (var part : parts) {
                result.append(" · ");
                if (includeSpecies) result.append(part.species().getName(false)).append(" ");
                result.append(Component.translatable("fluid.destroy_extras.fraction.measure",
                    Float.toString(part.concentration()), part.phase()));
            }
            return result;
        }
    }

    /** Порядок parts совпадает с Contents исходного стека. LegacyMixture.readNBT пропускает неизвестные молекулы,
     * из-за чего загрязнённая фракция могла бы выглядеть чистой. */
    public static Composition read(FluidStack stack) {
        var tag = stack.get(DestroyDataComponents.MIXTURE);
        if (stack.isEmpty() || tag == null || (tag.contains("Results")
            && (!(tag.get("Results") instanceof ListTag results) || !results.isEmpty()))) return null;
        float temperature = tag.contains("Temperature") ? tag.getFloat("Temperature") : 298F;
        if (!Float.isFinite(temperature) || temperature <= 0) return null;
        var list = tag.getList("Contents", Tag.TAG_COMPOUND);
        if (list.isEmpty()) return null;
        var parts = new ArrayList<Part>(list.size());
        var ids = new HashSet<String>();
        for (int i = 0; i < list.size(); i++) {
            var part = list.getCompound(i);
            String id = part.getString("Molecule");
            float concentration = part.getFloat("Concentration");
            if (!Float.isFinite(concentration) || concentration <= 0) return null;
            LegacySpecies molecule;
            try {
                molecule = LegacySpecies.getMolecule(id);
            } catch (RuntimeException invalidStructure) {
                return null;
            }
            if (molecule == null || !ids.add(molecule.getFullID())) return null;
            if (part.contains("Gaseous") && !part.contains("Gaseous", Tag.TAG_FLOAT)) return null;
            float gas = part.contains("Gaseous") ? part.getFloat("Gaseous")
                : temperature > molecule.getBoilingPoint() ? 1F : 0F;
            if (!Float.isFinite(gas) || gas < 0 || gas > 1) return null;
            parts.add(new Part(molecule, concentration, gas));
        }
        return new Composition(temperature, List.copyOf(parts));
    }
}
