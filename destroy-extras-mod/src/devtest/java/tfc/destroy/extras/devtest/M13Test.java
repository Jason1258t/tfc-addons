package tfc.destroy.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import java.util.List;
import net.dries007.tfc.common.component.mold.IMold;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingChemistry;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.metallurgy.MetallurgyStatus;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** M13: реальные JSON-партии, EE, блокировка, просадка и restart универсального процессора. */
final class M13Test {
    private static final BlockPos PROCESS = new BlockPos(30, -60, 10);
    private static final BlockPos BATTERY = PROCESS.east(2);
    private static final BlockPos SOURCE = PROCESS.west(2);
    private static int checks;
    private static int failures;

    private M13Test() {}

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("destroyextratest")
            .then(Commands.literal("aluminum").then(Commands.argument("stage", StringArgumentType.word())
                .executes(c -> aluminum(c, StringArgumentType.getString(c, "stage")))))
            .then(Commands.literal("m13environment").executes(M13Test::environment))
            .then(Commands.literal("m13build").executes(M13Test::build))
            .then(Commands.literal("m13load").then(Commands.argument("case", StringArgumentType.word())
                .executes(c -> load(c, StringArgumentType.getString(c, "case")))))
            .then(Commands.literal("m13power").then(Commands.argument("volts", DoubleArgumentType.doubleArg(0))
                .executes(c -> power(c, DoubleArgumentType.getDouble(c, "volts")))))
            .then(Commands.literal("m13restartcase").executes(M13Test::restartCase))
            .then(Commands.literal("m13balance").executes(M13Test::balance))
            .then(Commands.literal("m13report").executes(c -> {
                MetallurgicalProcessorBlockEntity p = process(c.getSource().getLevel());
                say(c, "M13 " + p.status() + " recipe=" + p.recipeId() + " progress=" + p.progress + " batches=" + p.batches
                    + " input=" + p.input.getFluidAmount() + " output=" + p.output.getFluidAmount() + "/" + p.secondaryOutput.getFluidAmount()
                    + " V=" + (p.device() == null ? 0 : p.device().measuredVoltage()) + " A=" + (p.device() == null ? 0 : p.device().measuredCurrent()));
                return Command.SINGLE_SUCCESS;
            }))
            .then(Commands.literal("m13assert").then(Commands.argument("case", StringArgumentType.word())
                .executes(c -> assertCase(c, StringArgumentType.getString(c, "case"))))));
    }

    /** На копии мира 0.11.1: отвергнуть прежний ложный выбор, не трогая сохранённую жидкость. */
    private static int aluminum(CommandContext<CommandSourceStack> c, String stage) throws CommandSyntaxException {
        reset();
        ServerLevel level = c.getSource().getLevel();
        var manager = level.getRecipeManager();
        var p = process(level);
        var digest = recipe(level, "bayer_digest");
        var seeded = recipe(level, "bayer_precipitation_seeded");
        var normal = recipe(level, "bayer_precipitation");
        var wash = recipe(level, "red_mud_washing");
        var hall = recipe(level, "hall_heroult");
        switch (stage) {
            case "saved" -> {
                // Именно SNBT, которым создано сохранение 0.11.1. У чисел в JSON рецепта может быть другой тип.
                CompoundTag original = TagParser.parseTag("""
                    {Fluid:{id:"destroy:mixture",amount:250,components:{"destroy:mixture":{
                      TranslationKey:"destroy_extras.fluid.recovered_sodium_hydroxide",
                      Contents:[{Molecule:"destroy:sodium_ion",Concentration:1},{Molecule:"destroy:hydroxide",Concentration:1},
                                {Molecule:"destroy:water",Concentration:4}]}}}}
                    """);
                CompoundTag actual = p.input.writeToNBT(level.registryAccess(), new CompoundTag());
                say(c, "M13 сохранение " + actual);
                say(c, "M13 образец промывки " + wash.getFluidResults().getFirst().save(level.registryAccess()));
                check(c, actual.equals(original), "мир 0.11.1: весь входной бак совпадает с исходным SNBT");
                check(c, p.device() != null && p.status() == MetallurgyStatus.IDLE && p.recipeId() == null
                    && p.progress == 0 && p.batches == 0 && p.output.isEmpty() && p.secondaryOutput.isEmpty(),
                    "мир 0.11.1: ложное осаждение снято без партии");
                check(c, digest.getFluidIngredients().getFirst().test(p.input.getFluid())
                    && !normal.getFluidIngredients().getFirst().test(p.input.getFluid())
                    && !seeded.getFluidIngredients().getFirst().test(p.input.getFluid()),
                    "мир 0.11.1: сохранённый возврат пригоден для боксита, осаждение отклонено");
            }
            case "world" -> {
                for (String id : new String[] {"destroy_extras:survival/metallurgical_processor",
                        "destroy_extras:survival/stabilized_tailings_brick", "tfc_ie_addon:arcfurnace/bauxite",
                        "tfc_ie_addon:heating/ore/small_bauxite", "tfcorewashing:tfc/heating/powder/bauxite",
                        "tfcorewashing:heating/pellet_bauxite", "tfcorewashing:heating/briquet_bauxite",
                        "tfc_plans_pellets:arc_furnace/pellet_bauxite", "tfc_plans_pellets:arc_furnace/briquet_bauxite",
                        "tfc:ore/heating/poor/aluminum", "tfc:ore/heating/normal/aluminum", "tfc:ore/heating/rich/aluminum",
                        "destroy:blasting/calcination", "destroy:smelting/calcination", "destroy:mixing/stainless_steel_inefficient"}) {
                    boolean active = manager.byKey(ResourceLocation.parse(id)).isPresent();
                    say(c, "M13 " + id + " active=" + active);
                    if (id.startsWith("destroy_extras:survival/")) check(c, active, id);
                }
                var cell = (tfc.destroy.extras.recipe.MembraneElectrolysisRecipe) manager
                    .byKey(DestroyExtras.rl("electrolysis/salt_water")).orElseThrow().value();
                var fresh = cell.getFluidResults().get(2);
                check(c, digest.getFluidIngredients().getFirst().test(fresh), "выход электролизёра подходит для боксита");
                for (var variant : java.util.List.of(normal, seeded)) {
                    var input = variant.getFluidIngredients().getFirst();
                    check(c, input.test(digest.getFluidResults().getFirst()) && !input.test(fresh)
                        && !input.test(p.input.getFluid()) && !input.test(recipe(level, "leach_malachite").getFluidResults().getFirst()),
                        "только алюминат, без подмены свежим, возвратным или медным раствором");
                    var recycle = variant.getFluidResults().getFirst().copy();
                    recycle.grow(wash.getFluidResults().getFirst().getAmount());
                    check(c, recycle.getAmount() <= 250 && (!variant.equals(seeded) || digest.getFluidIngredients().getFirst().test(recycle)),
                        "возврат с промывкой не превышает вход, с затравкой снова пригоден для боксита");
                }
                check(c, hall.getIngredients().get(1).test(stack("tfc:powder/coke", 1))
                    && hall.getIngredients().get(1).test(stack("immersiveengineering:dust_coke", 1))
                    && !hall.getIngredients().get(1).test(stack("minecraft:coal", 1)), "оба порошка кокса без обычного угля");
                check(c, recipe(level, "stabilize_red_mud").getIngredients().getFirst().test(wash.getRollableResults().getFirst().getStack()),
                    "железный остаток принимается на стабилизацию");
            }
            case "digest" -> {
                clear(level);
                power(level, 240);
                p.items.setStackInSlot(0, stack("tfc_ie_addon:powder/bauxite", 1));
                var cell = (tfc.destroy.extras.recipe.MembraneElectrolysisRecipe) manager
                    .byKey(DestroyExtras.rl("electrolysis/salt_water")).orElseThrow().value();
                p.input.setFluid(cell.getFluidResults().get(2).copyWithAmount(250));
                check(c, p.input.getFluidAmount() == 250, "порция из рецепта электролизёра");
            }
            case "seed" -> {
                check(c, p.batches == 1 && p.items.extractItem(3, 1, false).is(DestroyExtras.RED_MUD.get())
                    && p.input.isEmpty() && p.output.getFluidAmount() == 250, "боксит переработан, шлам отведён");
                p.items.setStackInSlot(2, new ItemStack(DestroyExtras.ALUMINUM_HYDROXIDE.get()));
                p.input.setFluid(p.output.drain(250, FluidAction.EXECUTE));
            }
            case "calcine" -> {
                ItemStack solid = p.items.extractItem(3, 1, false);
                check(c, p.batches == 2 && solid.is(DestroyExtras.ALUMINUM_HYDROXIDE.get()) && p.input.isEmpty()
                    && p.output.getFluidAmount() == 225 && p.items.extractItem(2, 1, false).is(DestroyExtras.ALUMINUM_HYDROXIDE.get()),
                    "сработала затравка, возврат 225 мБ, одна новая единица");
                p.output.setFluid(FluidStack.EMPTY);
                power(level, 600);
                p.items.setStackInSlot(0, solid);
            }
            case "smelt" -> {
                ItemStack solid = p.items.extractItem(3, 1, false);
                check(c, p.batches == 3 && solid.is(DestroyExtras.ALUMINA.get()) && p.output.getFluidAmount() == 50,
                    "получен глинозём, отведена вода");
                p.output.setFluid(FluidStack.EMPTY);
                p.items.setStackInSlot(0, solid);
                p.items.setStackInSlot(1, stack("immersiveengineering:dust_coke", 1));
                p.items.setStackInSlot(2, stack("tfc:ore/cryolite", 1));
            }
            case "cast" -> {
                check(c, p.batches == 4 && p.output.getFluidAmount() == 5 && p.secondaryOutput.getFluidAmount() == 50
                    && p.items.getStackInSlot(1).isEmpty() && p.items.getStackInSlot(2).is(stack("tfc:ore/cryolite", 1).getItem()),
                    "5 мБ, газ, расход кокса IE, криолит сохранён");
            }
            case "first" -> {
                clear(level);
                power(level, 240);
                var inlet = level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESS, Direction.WEST);
                check(c, inlet != null && inlet.fill(digest.getFluidResults().getFirst().copy(), FluidAction.EXECUTE) == 250,
                    "первое осаждение через западный порт без затравки");
            }
            case "wash" -> {
                var slots = level.getCapability(Capabilities.ItemHandler.BLOCK, PROCESS, Direction.UP);
                check(c, slots != null && p.batches == 1 && p.output.getFluidAmount() == 200
                    && slots.extractItem(3, 1, false).is(DestroyExtras.ALUMINUM_HYDROXIDE.get()), "первая затравка и 200 мБ");
                check(c, slots != null && slots.insertItem(0, new ItemStack(DestroyExtras.RED_MUD.get()), false).isEmpty()
                    && p.input.fill(new FluidStack(net.minecraft.world.level.material.Fluids.WATER, 250), FluidAction.EXECUTE) == 250,
                    "шлам и вода поданы без очистки выхода");
            }
            case "stabilize" -> {
                ItemStack residue = p.items.extractItem(3, 1, false);
                check(c, p.batches == 2 && p.output.getFluidAmount() == 225 && p.input.isEmpty()
                    && residue.is(stack("destroy_extras:iron_residue", 1).getItem()), "возврат объединился, остаток получен");
                p.items.insertItem(0, residue, false);
                p.items.insertItem(1, stack("tfc:powder/lime", 1), false);
            }
            case "brick" -> {
                var product = craft(level, p.items.extractItem(3, 1, false), stack("tfc:mortar", 1));
                check(c, p.batches == 3 && p.items.getStackInSlot(0).isEmpty() && p.items.getStackInSlot(1).isEmpty()
                    && product.is(stack("tfc:alabaster_brick", 1).getItem()) && product.getCount() == 1,
                    "стабилизированный остаток с раствором даёт один кирпич TFC");
            }
            case "bulk" -> {
                clear(level);
                power(level, 600);
                var slots = level.getCapability(Capabilities.ItemHandler.BLOCK, PROCESS, Direction.UP);
                check(c, slots != null && slots.insertItem(0, new ItemStack(DestroyExtras.ALUMINA.get(), 20), false).isEmpty()
                    && slots.insertItem(1, stack("immersiveengineering:dust_coke", 20), false).isEmpty()
                    && slots.insertItem(2, stack("tfc:ore/cryolite", 1), false).isEmpty(), "20 загрузок через предметный порт");
            }
            case "demold" -> {
                var outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESS, Direction.EAST);
                check(c, outlet != null && p.batches == 20 && p.output.getFluidAmount() == 100 && p.secondaryOutput.getFluidAmount() == 1000
                    && p.items.getStackInSlot(0).isEmpty() && p.items.getStackInSlot(1).isEmpty()
                    && p.items.getStackInSlot(2).is(stack("tfc:ore/cryolite", 1).getItem()), "20 партий, 100 мБ металла, 1000 мБ газа и криолит");
                var mold = IMold.get(stack("tfc:ceramic/ingot_mold", 1));
                check(c, mold != null && outlet != null && mold.fill(outlet.drain(100, FluidAction.EXECUTE), FluidAction.EXECUTE) == 100
                    && p.output.isEmpty(), "восточный порт → форма TFC без изменения объёма");
                ItemStack ingot = mold == null ? ItemStack.EMPTY : craft(level, mold.getContainer());
                check(c, ingot.is(stack("immersiveengineering:ingot_aluminum", 1).getItem()) && ingot.getCount() == 1,
                    "рецепт извлечения из формы дал один слиток IE");
                var press = manager.byKey(ResourceLocation.parse("create:pressing/compat/immersiveengineering/plate_aluminum"));
                check(c, press.isPresent() && press.get().value() instanceof PressingRecipe recipe
                    && recipe.matches(new SingleRecipeInput(ingot), level)
                    && recipe.getResultItem(level.registryAccess()).is(stack("immersiveengineering:plate_aluminum", 1).getItem()),
                    "холодный слиток принимает рецепт пресса Create для пластины IE");
            }
            default -> check(c, false, "неизвестный шаг");
        }
        return report(c);
    }

    private static ItemStack craft(ServerLevel level, ItemStack... items) {
        CraftingInput input = CraftingInput.of(items.length, 1, List.of(items));
        return level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
            .map(holder -> holder.value().assemble(input, level.registryAccess())).orElse(ItemStack.EMPTY);
    }

    private static int environment(CommandContext<CommandSourceStack> c) {
        reset();
        var recipes = c.getSource().getLevel().getRecipeManager().getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get());
        boolean bayer = net.neoforged.fml.ModList.get().isLoaded("tfc_ie_addon");
        int expected = bayer ? 29 : 24;
        check(c, recipes.size() == expected
            && recipes.stream().anyMatch(h -> h.id().equals(DestroyExtras.rl("industry/polymer_start")))
            && recipes.stream().anyMatch(h -> h.id().equals(DestroyExtras.rl("metallurgy/bayer_digest"))) == bayer
            && recipe(c.getSource().getLevel(), "regenerate_etchant").regeneration()
            && recipe(c.getSource().getLevel(), "regenerate_etchant_l1").regeneration(),
            "загружены оба режима регенерации, рецептов " + recipes.size() + "/" + expected + ", Bayer=" + bayer);
        for (RecipeHolder<MetallurgyRecipe> holder : recipes) {
            MetallurgyRecipe r = holder.value();
            check(c, r.voltage() == 240 || r.voltage() == 600, holder.id() + ": допустимый номинал EE");
        }
        check(c, recipe(c.getSource().getLevel(), "electrowin_copper").getFluidResults().getFirst().getAmount() == 5,
            "одна пыль даёт 5 мБ, базовая партия 20 — 100 мБ меди");
        check(c, recipe(c.getSource().getLevel(), "hall_heroult").catalyst().equals("tfc:ore/cryolite"),
            "Hall–Héroult требует постоянный криолитовый электролит");
        FluidStack copperSolution = recipe(c.getSource().getLevel(), "leach_malachite").getFluidResults().getFirst();
        LegacyMixture copperMixture = LegacyMixture.readNBT(copperSolution.getOrDefault(
            petrolpark.mc.destroy.DestroyDataComponents.MIXTURE, new net.minecraft.nbt.CompoundTag()));
        check(c, recipe(c.getSource().getLevel(), "electrowin_copper").getFluidIngredients().getFirst().test(copperSolution),
            "медный раствор соответствует рецепту электроэкстракции; Cu/S=" + copperMixture.getConcentrationOf(DestroyMolecules.COPPER_II)
                + "/" + copperMixture.getConcentrationOf(DestroyMolecules.SULFATE));
        MetallurgyRecipe nickel = recipe(c.getSource().getLevel(), "precipitate_nickel");
        check(c, nickel.getFluidIngredients().get(0).test(recipe(c.getSource().getLevel(), "leach_garnierite").getFluidResults().getFirst())
                && nickel.getFluidIngredients().get(1).test(recipe(c.getSource().getLevel(), "dissolve_nickel_sulfide").getFluidResults().get(1)),
            "никелевый раствор и сульфидный реагент соответствуют осаждению");
        MetallurgyRecipe regeneration = recipe(c.getSource().getLevel(), "regenerate_etchant");
        FluidStack spent = MixtureFluid.of(250, new LegacyMixture().addMolecule(DestroyMolecules.IRON_II, 6)
            .addMolecule(DestroyMolecules.COPPER_II, 3).addMolecule(DestroyMolecules.CHLORIDE, 18)
            .addMolecule(DestroyMolecules.WATER, 20));
        FluidStack chlorine = MixtureFluid.of(50, new LegacyMixture().addMolecule(DestroyMolecules.CHLORINE, 1));
        check(c, regeneration.getFluidIngredients().get(0).test(spent) && regeneration.getFluidIngredients().get(1).test(chlorine),
            "регенерация принимает отработанный FeCl₂/CuCl₂ и обязательный хлор");
        FluidStack aquaRegia = MixtureFluid.of(250, new LegacyMixture().addMolecule(DestroyMolecules.PROTON, 4)
            .addMolecule(DestroyMolecules.CHLORIDE, 3).addMolecule(DestroyMolecules.NITRATE, 1)
            .addMolecule(DestroyMolecules.WATER, 10));
        check(c, recipe(c.getSource().getLevel(), "precious_metals_recovery").getFluidIngredients().getFirst().test(aquaRegia),
            "кислотно-нитратное условие принимает царскую водку");
        return report(c);
    }

    private static int build(CommandContext<CommandSourceStack> c) {
        reset();
        ServerLevel level = c.getSource().getLevel();
        install(level, PROCESS);
        check(c, level.getBlockEntity(PROCESS) instanceof MetallurgicalProcessorBlockEntity, "процессор и EE-узлы установлены");
        return report(c);
    }

    static void install(ServerLevel level, BlockPos processor) {
        BlockPos battery = processor.east(2);
        place(level, processor, DestroyExtras.METALLURGY_BLOCK.get().defaultBlockState());
        place(level, battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        place(level, processor.west(2), DestroyExtrasTest.SOURCE_BLOCK.get().defaultBlockState());
        wire(level, battery, 0, processor, 0);
        wire(level, battery, 1, processor, 1);
        power(level, battery, 600);
    }

    private static int load(CommandContext<CommandSourceStack> c, String testCase) {
        reset();
        ServerLevel level = c.getSource().getLevel();
        clear(level);
        power(level, switch (testCase) {
            case "leach", "blocked", "bayer" -> 240;
            default -> 600;
        });
        switch (testCase) {
            case "regen_l1", "regen_control", "regen_strong", "regen_impure" -> {
                FluidStack input;
                if (testCase.equals("regen_l1")) {
                    // Проба реального бака после industrypcb result. Сам бак не опустошаем.
                    var tank = level.getCapability(Capabilities.FluidHandler.BLOCK, new BlockPos(30, -60, 20), Direction.WEST);
                    if (tank == null || tank.getFluidInTank(0).getAmount() != 500)
                        throw new IllegalStateException("Missing L1 waste tank");
                    input = tank.drain(250, FluidAction.SIMULATE).copy();
                } else {
                    boolean strong = testCase.equals("regen_strong");
                    var solution = new LegacyMixture().addMolecule(DestroyMolecules.IRON_II, 6)
                        .addMolecule(DestroyMolecules.CHLORIDE, strong ? 18 : 12).addMolecule(DestroyMolecules.WATER, 20);
                    if (strong) solution.addMolecule(DestroyMolecules.COPPER_II, 3);
                    input = MixtureFluid.of(250, solution);
                }
                var gas = new LegacyMixture().addMolecule(DestroyMolecules.CHLORINE, 1);
                if (testCase.equals("regen_impure")) gas.addMolecule(DestroyMolecules.COPPER_II, 1);
                var chlorine = MixtureFluid.of(50, gas);
                var inputs = recipe(level, testCase.equals("regen_l1") ? "regenerate_etchant_l1" : "regenerate_etchant").getFluidIngredients();
                process(level).input.setFluid(input);
                process(level).reagent.setFluid(chlorine);
                say(c, "REG feed=" + testCase + " accepted=" + inputs.getFirst().test(input)
                    + " chlorine=" + inputs.get(1).test(chlorine));
                return balance(c);
            }
            case "leach", "blocked" -> {
                process(level).items.setStackInSlot(0, stack("tfc:powder/malachite", 1));
                process(level).input.setFluid(mixture(250, 2, 1, 10));
                if (testCase.equals("blocked")) process(level).output.setFluid(new FluidStack(net.minecraft.world.level.material.Fluids.WATER, 8000));
            }
            case "electrowin" -> {
                FluidStack solution = recipe(level, "leach_malachite").getFluidResults().getFirst().copy();
                solution.setAmount(5000);
                process(level).input.setFluid(solution);
            }
            case "sag", "persisted" -> process(level).input.setFluid(recipe(level, "leach_malachite").getFluidResults().getFirst().copy());
            case "bayer" -> {
                process(level).items.setStackInSlot(0, stack("tfc_ie_addon:powder/bauxite", 1));
                LegacyMixture m = new LegacyMixture().addMolecule(DestroyMolecules.SODIUM_ION, 1)
                    .addMolecule(DestroyMolecules.HYDROXIDE, 1).addMolecule(DestroyMolecules.WATER, 4);
                process(level).input.setFluid(MixtureFluid.of(250, m));
            }
            case "hall" -> {
                process(level).items.setStackInSlot(0, new ItemStack(DestroyExtras.ALUMINA.get(), 20));
                process(level).items.setStackInSlot(1, stack("tfc:powder/coke", 20));
                process(level).items.setStackInSlot(2, stack("tfc:ore/cryolite", 1));
            }
            default -> check(c, false, "неизвестный сценарий " + testCase);
        }
        return Command.SINGLE_SUCCESS;
    }

    /** Измерение обеих сторон. Наличие выхода не означает сохранения металла. */
    private static int balance(CommandContext<CommandSourceStack> c) {
        var level = c.getSource().getLevel();
        reportBalance(level, PROCESS, line -> say(c, line));
        return Command.SINGLE_SUCCESS;
    }

    static void reportBalance(ServerLevel level, BlockPos pos, java.util.function.Consumer<String> out) {
        var p = (MetallurgicalProcessorBlockEntity) level.getBlockEntity(pos);
        out.accept("REG tick=" + level.getGameTime() + " recipe=" + p.recipeId() + " batches=" + p.batches
            + " progress=" + p.progress + " volts=" + (p.device() == null ? 0 : p.device().measuredVoltage()));
        for (var tank : List.of(p.input, p.reagent, p.output, p.secondaryOutput)) {
            var stack = tank.getFluid();
            String role = tank == p.input ? "input" : tank == p.reagent ? "chlorine" : tank == p.output ? "return" : "side";
            out.accept("REG " + role + " mb=" + stack.getAmount()
                + " FeIII=" + EtchingChemistry.moles(stack, DestroyMolecules.IRON_III)
                + " FeII=" + EtchingChemistry.moles(stack, DestroyMolecules.IRON_II)
                + " CuII=" + EtchingChemistry.moles(stack, DestroyMolecules.COPPER_II));
        }
    }

    private static int assertCase(CommandContext<CommandSourceStack> c, String testCase) {
        reset();
        ServerLevel level = c.getSource().getLevel();
        MetallurgicalProcessorBlockEntity p = process(level);
        switch (testCase) {
            case "leach" -> {
                check(c, p.batches == 1 && p.items.getStackInSlot(0).isEmpty(), "малахит израсходован одной партией");
                check(c, p.items.getStackInSlot(3).is(DestroyExtras.GANGUE.get()), "пустая порода выделена отдельно");
                check(c, p.output.getFluidAmount() == 250 && p.output.getFluid().getComponents().toString().contains("copper_ii"),
                    "получено 250 мБ медного раствора по JSON");
            }
            case "electrowin" -> {
                check(c, p.batches == 1 && p.output.getFluidAmount() == 5 && p.output.getFluid().getFluid().toString().contains("copper"),
                    "электролиз выдал 5 мБ существующей TFC-меди");
                check(c, p.secondaryOutput.getFluidAmount() == 200, "200 мБ кислоты возвращены в контур");
                check(c, p.device() != null && p.device().hasWorkingPower() && close(p.device().measuredVoltage(), 600, 0.3)
                    && close(p.device().measuredCurrent(), 8, 0.1), "электроэкстракция работает при 600 В / 8 А");
            }
            case "bayer" -> {
                check(c, p.batches == 1 && p.items.getStackInSlot(3).is(DestroyExtras.RED_MUD.get()), "Bayer выделяет красный шлам");
                check(c, p.output.getFluidAmount() == 250, "алюминатный раствор сохраняет объём 250 мБ");
            }
            case "hall" -> {
                check(c, p.batches == 1 && p.output.getFluidAmount() == 5, "одна глинозёмная партия даёт 5 мБ алюминия");
                check(c, p.items.getStackInSlot(0).getCount() == 19 && p.items.getStackInSlot(1).getCount() == 19,
                    "глинозём и углерод расходуются строго по одному");
                check(c, p.items.getStackInSlot(2).getCount() == 1 && p.secondaryOutput.getFluidAmount() == 50,
                    "криолит сохранён, анодные газы выведены");
                check(c, p.device() != null && close(p.device().measuredCurrent(), 16, 0.2), "ванна потребляет 16 А при 600 В");
            }
            case "blocked" -> {
                check(c, p.status() == MetallurgyStatus.BLOCKED_OUTPUT && p.batches == 0, "полный выход блокирует всю партию");
                check(c, p.items.getStackInSlot(0).getCount() == 1 && p.input.getFluidAmount() == 250, "входы не потеряны при блокировке");
            }
            case "sag_settled" -> {
                check(c, p.progress > 0, "перед просадкой есть незавершённый прогресс");
                power(level, 200);
                source(level).savedM4.putInt("Progress", p.progress);
                source(level).setChanged();
            }
            case "sag" -> {
                int progressDelta = p.progress - source(level).savedM4.getInt("Progress");
                check(c, p.status() == MetallurgyStatus.WAITING_FOR_POWER && progressDelta >= 0 && progressDelta <= 1,
                    "200 В останавливает процесс после не более чем одного переходного тика");
                check(c, p.batches == 0 && p.input.getFluidAmount() == 250, "просадка не расходует раствор");
            }
            case "persisted" -> {
                check(c, source(level).savedM4.getInt("Progress") > 0 && p.progress == source(level).savedM4.getInt("Progress"),
                    "restart восстановил точный прогресс");
                check(c, p.batches == 0 && p.input.getFluidAmount() == 250, "restart не повторил и не потерял партию");
            }
            default -> check(c, false, "неизвестная проверка " + testCase);
        }
        return report(c);
    }

    private static int restartCase(CommandContext<CommandSourceStack> c) {
        reset();
        MetallurgicalProcessorBlockEntity p = process(c.getSource().getLevel());
        check(c, p.progress > 0 && p.progress < 300, "перед restart есть незавершённая партия");
        source(c.getSource().getLevel()).savedM4.putInt("Progress", p.progress);
        source(c.getSource().getLevel()).setChanged();
        power(c.getSource().getLevel(), 0);
        return report(c);
    }

    private static FluidStack mixture(int amount, float protons, float sulfate, float water) {
        LegacyMixture m = new LegacyMixture().addMolecule(DestroyMolecules.PROTON, protons)
            .addMolecule(DestroyMolecules.SULFATE, sulfate).addMolecule(DestroyMolecules.WATER, water);
        return MixtureFluid.of(amount, m);
    }

    private static MetallurgyRecipe recipe(ServerLevel level, String name) {
        return (MetallurgyRecipe) level.getRecipeManager().byKey(DestroyExtras.rl("metallurgy/" + name)).orElseThrow().value();
    }

    private static ItemStack stack(String id, int count) { return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)), count); }
    private static MetallurgicalProcessorBlockEntity process(ServerLevel level) { return (MetallurgicalProcessorBlockEntity) level.getBlockEntity(PROCESS); }
    private static TestSourceBlockEntity source(ServerLevel level) { return (TestSourceBlockEntity) level.getBlockEntity(SOURCE); }
    private static void clear(ServerLevel level) {
        MetallurgicalProcessorBlockEntity p = process(level);
        for (int i = 0; i < 5; i++) p.items.setStackInSlot(i, ItemStack.EMPTY);
        p.input.setFluid(FluidStack.EMPTY); p.reagent.setFluid(FluidStack.EMPTY); p.output.setFluid(FluidStack.EMPTY); p.secondaryOutput.setFluid(FluidStack.EMPTY);
        p.progress = 0; p.batches = 0;
    }
    private static int power(CommandContext<CommandSourceStack> c, double volts) { power(c.getSource().getLevel(), volts); return Command.SINGLE_SUCCESS; }
    private static void power(ServerLevel level, double volts) {
        power(level, BATTERY, volts);
    }
    static void power(ServerLevel level, BlockPos battery, double volts) {
        CreativeBatteryDevice b = DevicesSavedData.load(level).getDevice(battery, CreativeBatteryDevice.class);
        b.voltage = volts; b.acFrequency = 0; DevicesSavedData.load(level).setDirty();
    }
    static void wire(ServerLevel level, BlockPos a, int na, BlockPos b, int nb) {
        for (BlockPos pos : new BlockPos[] {a, b}) if (level.getBlockState(pos).getBlock() instanceof ElectricalDeviceBlock<?> block) block.ensureNodesExist(level, pos, level.getBlockState(pos));
        InfrastructureSavedData.load(level).connect(new InWorldNode(na, a), new InWorldNode(nb, b), CEEWireTypes.COPPER.get());
    }
    private static void place(ServerLevel level, BlockPos pos, BlockState state) { level.setBlock(pos, state, Block.UPDATE_ALL); }
    private static boolean close(double a, double b, double t) { return Math.abs(a - b) <= t; }
    private static void reset() { checks = 0; failures = 0; }
    private static void say(CommandContext<CommandSourceStack> c, String text) { c.getSource().sendSystemMessage(Component.literal(text)); }
    private static void check(CommandContext<CommandSourceStack> c, boolean ok, String label) {
        checks++; if (!ok) failures++;
        say(c, "DESTROYEXTRATEST " + (ok ? "OK " : "FAIL ") + label);
    }
    private static int report(CommandContext<CommandSourceStack> c) {
        say(c, "DESTROYEXTRATEST " + (failures == 0 && checks > 0 ? "PASS " : "FAIL ") + (checks - failures) + "/" + checks);
        return failures == 0 && checks > 0 ? Command.SINGLE_SUCCESS : 0;
    }
}
