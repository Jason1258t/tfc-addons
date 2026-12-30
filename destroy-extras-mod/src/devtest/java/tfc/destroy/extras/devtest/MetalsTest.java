package tfc.destroy.extras.devtest;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.content.rotor.StatorBlock;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import java.util.List;
import net.dries007.tfc.common.component.mold.Vessel;
import net.minecraft.core.Direction;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.dries007.tfc.common.blockentities.QuernBlockEntity;
import net.dries007.tfc.common.recipes.HeatingRecipe;
import net.dries007.tfc.common.recipes.QuernRecipe;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.metallurgy.MetallurgyStatus;
import tfc.destroy.extras.recipe.MembraneElectrolysisRecipe;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** B1. Four independent samples per grade. Server ticks run the machines, commands transfer products. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class MetalsTest {
    private record Grade(String name, int direct, int kube, int crossover) {
        int portions() { return direct / 5 + 1; }
        int volume() { return 250 * portions(); }
        ItemStack ore() { return stack("tfc_ie_addon:ore/" + name + "_bauxite", 1); }
        ResourceLocation digest() { return DestroyExtras.rl("metallurgy/bayer_digest_" + name); }
    }
    private static final List<Grade> GRADES = List.of(new Grade("small", 10, 1, 2),
        new Grade("poor", 10, 2, 3), new Grade("normal", 20, 4, 5), new Grade("rich", 30, 6, 7));
    private final CommandSourceStack source;
    private final ServerLevel level;

    private MetalsTest(CommandSourceStack source) {
        this.source = source;
        this.level = source.getLevel();
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industrymetals").requires(s -> s.hasPermission(2));
        for (String step : List.of("build", "feed", "buildLine", "loadLine", "release", "selection", "digest", "recycle", "calcine", "power", "metal", "entry", "paths", "returns", "basins", "recover", "dust", "dustResult"))
            root.then(Commands.literal(step).executes(c -> new MetalsTest(c.getSource()).run(step)));
        event.getDispatcher().register(root);
    }

    private int run(String step) {
        try {
            if (step.equals("dust")) DustTest.run(source);
            else if (step.equals("basins")) DustTest.install(source);
            else if (step.equals("recover")) DustTest.recover(source);
            else if (step.equals("dustResult")) DustTest.result(source);
            else if (step.equals("entry")) { copperWire(); entry(); }
            else if (step.equals("paths")) paths();
            else if (step.equals("returns")) returns();
            else for (int i = 0; i < GRADES.size(); i++) {
                Grade grade = GRADES.get(i);
                for (int sample = 0; sample < 4; sample++) {
                    var pos = new BlockPos(5 + sample * 9, -49, 4 + i * 8);
                    runSample(step, grade, pos, sample);
                }
                report(step, grade);
            }
            say("B1 " + step + " passed=1");
            return 1;
        } catch (RuntimeException | AssertionError | LinkageError error) {
            error.printStackTrace();
            source.sendFailure(Component.literal("B1 ASSERTFAIL " + step + " " + error));
            return 0;
        }
    }

    private void runSample(String step, Grade grade, BlockPos pos, int sample) {
        BlockPos side = pos.south(2), mill = pos.south(4);
        int n = grade.portions(), volume = grade.volume();
        boolean generator = grade.name.equals("normal") && sample == 3;
        if (step.equals("build") || step.equals("buildLine")) {
            for (BlockPos center : List.of(pos, side)) {
                if (center.equals(pos) && generator) {
                    alternator(pos);
                    continue;
                }
                M13Test.install(level, center);
            }
            if (step.equals("buildLine")) return;
            level.setBlockAndUpdate(mill.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(mill, BuiltInRegistries.BLOCK.get(id("tfc:quern")).defaultBlockState());
            return;
        }
        var p = (MetallurgicalProcessorBlockEntity) level.getBlockEntity(pos);
        var wash = (MetallurgicalProcessorBlockEntity) level.getBlockEntity(side);
        var quern = (QuernBlockEntity) level.getBlockEntity(mill);
        String label = grade.name + "/" + sample + " " + p.status() + " id=" + p.recipeId()
            + " batches=" + p.batches + " progress=" + p.progress + " input=" + p.input.getFluidAmount()
            + " output=" + p.output.getFluidAmount()
            + (p.device() == null ? " no device" : " V=" + p.device().measuredVoltage() + " I=" + p.device().measuredCurrent())
            + (generator ? " rpm=" + motor(pos).getSpeed() : " source=" + batteryVoltage(pos));
        var digest = (MetallurgyRecipe) level.getRecipeManager().byKey(grade.digest()).orElseThrow().value();
        switch (step) {
            case "feed", "loadLine" -> {
                // Configure after block initialization, as in the M13 digest and wash fixtures.
                if (generator) motor(pos).generatedSpeed.setValue(56);
                else {
                    if (grade.name.equals("small") && sample == 3) say("B1 before feed " + label);
                    M13Test.power(level, pos.east(2), 240);
                }
                M13Test.power(level, side.east(2), 240);
                if (step.equals("feed")) {
                    quern.setHandstoneFromOutsideWorld();
                    quern.getInventory().setStackInSlot(1, grade.ore());
                    require(quern.startGrinding(), label + " quern");
                }
                var cell = (MembraneElectrolysisRecipe) level.getRecipeManager()
                    .byKey(DestroyExtras.rl("electrolysis/salt_water")).orElseThrow().value();
                p.items.setStackInSlot(sample % 2, grade.ore());
                if (step.equals("loadLine")) {
                    require(p.input.fill(cell.getFluidResults().get(2).copyWithAmount(volume), EXECUTE) == volume, label);
                    return;
                }
                p.input.setFluid(cell.getFluidResults().get(2).copyWithAmount(volume - (sample == 0 ? 1 : 0)));
                if (sample == 1) p.output.setFluid(digest.getFluidResults().getFirst().copyWithAmount(8001 - volume));
                if (sample == 2) p.items.setStackInSlot(3, new ItemStack(DestroyExtras.RED_MUD.get(), 65 - n));
            }
            case "release" -> {
                if (sample == 3) say("B1 loaded " + label);
                require(p.batches == 0 && p.items.getStackInSlot(sample % 2).is(grade.ore().getItem()), label);
                if (sample == 0) {
                    require(p.status() == MetallurgyStatus.IDLE && p.progress == 0 && p.input.getFluidAmount() == volume - 1, label);
                    require(p.input.fill(p.input.getFluid().copyWithAmount(1), EXECUTE) == 1, label);
                } else if (sample < 3) {
                    require(p.status() == MetallurgyStatus.BLOCKED_OUTPUT && p.progress == 0
                        && p.input.getFluidAmount() == volume && grade.digest().equals(p.recipeId()), label);
                    if (sample == 1) require(p.output.drain(8000, EXECUTE).getAmount() == 8001 - volume, label);
                    else require(p.items.extractItem(3, 64, false).getCount() == 65 - n, label);
                } else require(p.progress > 0 && grade.digest().equals(p.recipeId()), label);
            }
            case "selection" -> {
                require(p.progress > 0 && grade.digest().equals(p.recipeId()) && digest.getProcessingDuration() == n * 300, label);
                if (generator) powerReading(p, 56);
                var inventory = quern.getInventory();
                var ground = inventory.getStackInSlot(2);
                require(!quern.isGrinding() && inventory.getStackInSlot(1).isEmpty()
                    && ground.is(stack("tfc_ie_addon:powder/bauxite", 1).getItem())
                    && ItemStack.matches(ground, QuernRecipe.getRecipe(grade.ore()).assemble(grade.ore())), label + " " + ground);
                require(ground.getCount() == grade.kube || ground.getCount() == grade.crossover, label + " " + ground);
            }
            case "digest" -> {
                require(p.batches == 1 && p.input.isEmpty() && p.items.getStackInSlot(sample % 2).isEmpty()
                    && FluidStack.matches(p.output.getFluid(), digest.getFluidResults().getFirst())
                    && p.output.getFluidAmount() == volume, label);
                if (sample == 3) say("B1 digest " + label);
                var mud = p.items.extractItem(3, 64, false);
                require(mud.is(DestroyExtras.RED_MUD.get()) && mud.getCount() == n, label);
                wash.items.setStackInSlot(0, mud);
                wash.input.setFluid(new FluidStack(Fluids.WATER, volume));
                p.items.setStackInSlot(2, new ItemStack(DestroyExtras.ALUMINUM_HYDROXIDE.get()));
                p.input.setFluid(p.output.drain(volume, EXECUTE));
            }
            case "recycle" -> {
                require(p.batches == 1 + n && p.input.isEmpty() && p.output.getFluidAmount() == n * 225
                    && wash.batches == n && wash.input.isEmpty() && wash.output.getFluidAmount() == n * 25
                    && wash.items.getStackInSlot(0).isEmpty() && wash.items.getStackInSlot(3).getCount() == n, label);
                require(p.items.extractItem(2, 1, false).is(DestroyExtras.ALUMINUM_HYDROXIDE.get()), label + " seed");
                var solid = p.items.extractItem(3, 64, false);
                require(solid.is(DestroyExtras.ALUMINUM_HYDROXIDE.get()) && solid.getCount() == n, label);
                require(wash.input.fill(p.output.drain(volume, EXECUTE), EXECUTE) == n * 225
                    && wash.input.fill(wash.output.drain(volume, EXECUTE), EXECUTE) == n * 25
                    && digest.getFluidIngredients().getFirst().test(wash.input.getFluid()), label + " return");
                if (sample == 3) say("B1 recycle " + grade.name + " recovered=" + wash.input.getFluidAmount()
                    + " leftover=" + p.output.getFluidAmount() + "/" + wash.output.getFluidAmount());
                if (generator) motor(pos).generatedSpeed.setValue(139);
                else M13Test.power(level, pos.east(2), 600);
                p.items.setStackInSlot(0, solid);
            }
            case "calcine" -> {
                var alumina = p.items.extractItem(3, 64, false);
                require(p.batches == 1 + 2*n && alumina.is(stack("destroy_extras:alumina", 1).getItem())
                    && alumina.getCount() == n && p.items.getStackInSlot(0).isEmpty()
                    && p.output.drain(8000, EXECUTE).getAmount() == n * 50, label);
                p.items.setStackInSlot(0, alumina);
                p.items.setStackInSlot(1, stack("immersiveengineering:dust_coke", n));
                p.items.setStackInSlot(2, stack("tfc:ore/cryolite", 1));
            }
            case "power" -> {
                if (generator) {
                    require(DestroyExtras.rl("metallurgy/hall_heroult").equals(p.recipeId()), label);
                    powerReading(p, 139);
                }
            }
            case "metal" -> require(p.batches == 1 + 3*n && p.items.getStackInSlot(0).isEmpty()
                && p.items.getStackInSlot(1).isEmpty() && p.items.getStackInSlot(2).is(stack("tfc:ore/cryolite", 1).getItem())
                && p.output.getFluid().getFluid() == BuiltInRegistries.FLUID.get(id("tfc_ie_addon:metal/aluminum"))
                && p.output.getFluidAmount() == grade.direct + 5 && p.secondaryOutput.getFluidAmount() == n * 50
                && wash.input.getFluidAmount() == volume, label);
            default -> throw new IllegalArgumentException(step);
        }
    }

    static ResourceLocation id(String key) { return ResourceLocation.parse(key); }
    static ItemStack stack(String key, int count) {
        var result = new ItemStack(BuiltInRegistries.ITEM.get(id(key)), count);
        require(!result.isEmpty(), "unknown " + key);
        return result;
    }
    static void require(boolean value, String message) { if (!value) throw new IllegalStateException(message); }
    private void say(String line) { source.sendSystemMessage(Component.literal(line)); }

    private void report(String step, Grade grade) {
        if (step.equals("selection")) {
            var quern = QuernRecipe.getRecipe(grade.ore());
            var selected = key(quern);
            int per = quern.assemble(grade.ore()).getCount();
            String crossover = "tfc_ie_addon:quern/powder/bauxite_" + grade.name;
            String kube = "tfc:ore/quern/" + grade.name + "_aluminum";
            require(selected.equals(id(per == grade.crossover ? crossover : kube)), "quern winner " + selected);
            var recipes = level.getRecipeManager();
            for (String candidate : List.of(crossover, kube)) {
                var value = (QuernRecipe) recipes.byKey(id(candidate)).orElseThrow().value();
                require(value.matches(grade.ore()) && value.assemble(grade.ore()).getCount()
                    == (candidate.equals(kube) ? grade.kube : grade.crossover), candidate);
            }
            int amount = melt(grade.ore().copyWithCount(4), "tfc_ie_addon:metal/aluminum");
            require(amount == grade.direct * 4, "direct=" + amount);
            say("B1 " + grade.name + " x4 heat=" + key(HeatingRecipe.getRecipe(grade.ore()))
                + " mB=" + amount + " quern=" + selected + " powder=" + 4*per
                + " arcIngots=" + 4*per/20 + " remainder=" + 4*per%20 + " processor=" + grade.digest());
        } else if (step.equals("metal")) {
            say("B1 " + grade.name + " x4 metal=" + 4*(grade.direct + 5) + " caustic=" + 4*grade.volume()
                + " returned=" + 4*grade.volume() + " waterIn=" + 4*grade.volume() + " coke=" + 4*grade.portions()
                + " waterOut=" + 200*grade.portions() + " gas=" + 200*grade.portions());
        }
    }

    private ResourceLocation key(Object recipe) {
        return level.getRecipeManager().getRecipes().stream().filter(r -> r.value() == recipe)
            .findFirst().orElseThrow().id();
    }

    // Exercise the TFC container, including the ingredient cache, stacked multiplication and fluid alloy.
    private int melt(ItemStack items, String expected) {
        var vessel = Vessel.get(stack("tfc:ceramic/vessel", 1));
        var heating = HeatingRecipe.getRecipe(items);
        require(heating != null && heating.matches(items), "no heating " + items);
        ItemStack left = items.copy();
        for (int i = 0; i < 4 && !left.isEmpty(); i++) left = vessel.insertItem(i, left, false);
        require(left.isEmpty(), "vessel rejected " + left);
        vessel.setTemperature(heating.getTemperature() - 1);
        require(!vessel.hasFluidContent(), "early melt " + items);
        vessel.setTemperature(heating.getTemperature() + 10);
        var fluid = vessel.getFluidInTank(0);
        require(!fluid.isEmpty() && fluid.getFluid() == BuiltInRegistries.FLUID.get(id(expected))
            && vessel.contents().stream().allMatch(ItemStack::isEmpty), items + " -> " + fluid);
        return fluid.getAmount();
    }

    private void arc(String name, String input, int count, String metal, int ingots) {
        var stack = stack(input, count);
        var empty = net.minecraft.core.NonNullList.<ItemStack>create();
        var holder = blusunrize.immersiveengineering.api.crafting.ArcFurnaceRecipe.findRecipe(level, stack, empty);
        require(holder != null && holder.id().equals(id(name)), name + " selected=" + (holder == null ? "-" : holder.id()));
        var recipe = holder.value();
        require(!recipe.matches(stack.copyWithCount(count - 1), empty) && recipe.input.getCount() == count, name);
        var out = recipe.generateActualOutput(stack, empty, 1L);
        require(out.size() == 1 && ItemStack.matches(out.getFirst(), stack(metal, ingots)), name + " " + out);
        say("B1 arc selection " + name + " x" + count + " -> " + out);
    }

    private void returns() {
        String al = "tfc_ie_addon:metal/aluminum", ingot = "immersiveengineering:ingot_aluminum";
        var recipes = level.getRecipeManager();
        var digest = (MetallurgyRecipe) recipes.byKey(DestroyExtras.rl("metallurgy/bayer_digest")).orElseThrow().value();
        var hall = (MetallurgyRecipe) recipes.byKey(DestroyExtras.rl("metallurgy/hall_heroult")).orElseThrow().value();
        String powder = "tfc_ie_addon:powder/bauxite";
        require(digest.getIngredients().getFirst().test(stack(powder, 1))
            && digest.getFluidResults().getFirst().getAmount() == 250 && hall.getFluidResults().getFirst().getAmount() == 5,
            "powder unit");
        for (Grade grade : GRADES) {
            var ore = (MetallurgyRecipe) recipes.byKey(grade.digest()).orElseThrow().value();
            var items = ore.getIngredients().getFirst().getItems();
            require(items.length == 1 && items[0].is(grade.ore().getItem()), "non-ore bonus " + grade.name);
            for (var holder : recipes.getAllRecipesFor(RecipeType.CRAFTING)) {
                var product = holder.value().getResultItem(level.registryAccess());
                require(!product.is(grade.ore().getItem()), "check ore source " + holder.id());
            }
        }
        require(recipes.byKey(id("tfcorewashing:crafting/powders/hammering/aluminum_from_nugget")).isEmpty(),
            "competing powder recipe");
        craft("immersiveengineering:crafting/ingot_aluminum_to_nugget_aluminum", 1, "immersiveengineering:nugget_aluminum", 9, ingot);
        craft("tfcorewashing:crafting/powders/hammering/aluminum_from_nugget_tfcieaddon", 1, powder, 2,
            "tfc:metal/hammer/copper", "immersiveengineering:nugget_aluminum");
        String pellet = "tfcorewashing:pellet_bauxite", briquet = "tfcorewashing:briquet_bauxite";
        craft("tfcorewashing:crafting/pellet/bauxite", 2, pellet, 1, powder, powder, powder, powder);
        craft("tfcorewashing:crafting/briquet/bauxite", 2, briquet, 1, pellet, pellet, pellet, pellet);
        craft("tfcorewashing:crafting/uncompress_briquet/bauxite", 1, pellet, 4, briquet);
        craft("tfcorewashing:crafting/uncompress_pellet/bauxite", 1, powder, 4, pellet);
        require(recipes.byKey(id("tfcorewashing:tfc/heating/powder/bauxite")).isEmpty(), "AOCI powder heating");
        arc("tfc_ie_addon:arcfurnace/bauxite", powder, 20, ingot, 1);
        for (String form : List.of("pellet_bauxite", "briquet_bauxite")) {
            int amount = form.startsWith("pellet") ? 20 : 80;
            String item = "tfcorewashing:" + form;
            require(melt(stack(item, 1), al) == amount, form);
            arc("tfc_plans_pellets:arc_furnace/" + form, item, 5, ingot, amount / 20);
        }
        for (String metal : List.of("aluminum", "copper")) {
            String item = "destroy_extras:" + metal + "_dust";
            String base = "tfc_plans:metal_dusts/" + metal + "/";
            var crushed = recipes.byKey(id(base + "crushing")).orElseThrow().value();
            require(ItemStack.matches(crushed.getResultItem(level.registryAccess()), stack(item, 14))
                && crushed.getIngredients().getFirst().test(stack(metal.equals("aluminum") ? ingot : "tfc:metal/ingot/copper", 1)),
                "crushing " + metal);
            int total = 0;
            for (int i = 0; i < 14; i++)
                total += melt(stack(item, 1), metal.equals("aluminum") ? al : "tfc:metal/copper");
            require(total == 98, "dust " + metal + "=" + total);
            int[] counts = {2, 7, 14, 28, 56};
            int index = 0;
            for (String size : List.of("mini", "small", "ingot", "double", "large")) {
                var briquette = stack("kubejs:dust_briquette/" + size + "/" + metal, 1);
                var heat = HeatingRecipe.getRecipe(briquette);
                var out = heat.assembleFluid(briquette);
                require(out.getAmount() == 7 * counts[index++] && out.getFluid() == HeatingRecipe.getRecipe(stack(item, 1))
                    .assembleFluid(stack(item, 1)).getFluid(), "dust briquette " + briquette);
            }
            say("B1 melt " + metal + " dust=14 mB=" + total + " briquettes=14/49/98/196/392");
            arc(base + "arc_furnace", item, 14, metal.equals("aluminum") ? ingot : "tfc:metal/ingot/copper", 1);
        }
        say("B1 returns nugget=9x2x5 pellet=20 briquet=80 Cu/Al dust=14x7=98");
    }

    private void craft(String recipe, int width, String output, int count, String... ids) {
        var grid = CraftingInput.of(width, ids.length / width, java.util.Arrays.stream(ids)
            .map(s -> s.isEmpty() ? ItemStack.EMPTY : stack(s, 1)).toList());
        craft(recipe, output, count, grid);
    }

    private void craft(String recipe, String output, int count, CraftingInput grid) {
        var results = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level);
        var selected = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level)
            .orElseThrow(() -> new IllegalStateException("missing " + recipe));
        var product = selected.value().assemble(grid, level.registryAccess());
        say("B1 craft " + selected.id() + " matches=" + results.size() + " -> " + product);
        require(ItemStack.matches(product, stack(output, count)) && selected.id().equals(id(recipe)), recipe);
    }

    private void copperWire() {
        var grid = CraftingInput.of(1, 1, List.of(stack("tfc:metal/ingot/copper", 1)));
        var recipes = level.getRecipeManager();
        var matches = recipes.getRecipesFor(RecipeType.CRAFTING, grid, level);
        var selected = recipes.getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow();
        var nuggets = selected.value().assemble(grid, level.registryAccess());
        say("B1 copper " + selected.id() + " candidates=" + matches.stream().map(h -> h.id()).toList()
            + " -> " + nuggets);
        // Both Create and IE can unpack the same ingot. Check every loaded output, then use the actual winner.
        for (var holder : matches) {
            var out = holder.value().assemble(grid, level.registryAccess());
            require(out.getCount() == 9 && (out.is(stack("create:copper_nugget", 1).getItem())
                || out.is(stack("immersiveengineering:nugget_copper", 1).getItem())), holder.id() + " " + out);
        }
        var input = CraftingInput.of(1, 3, List.of(nuggets.split(1), nuggets.split(1), nuggets.split(1)));
        craft("electroenergetics:crafting/copper_wire", "electroenergetics:copper_wire", 1, input);
        require(nuggets.getCount() == 6, "copper remainder");
    }

    // Independent read-only recipe groups. Report both diagnostics in the same RCON response.
    private void paths() {
        var problems = new java.util.ArrayList<String>();
        for (String group : List.of("entryIron", "returns")) {
            try {
                if (group.equals("entryIron")) entry(); else returns();
                say("B1 " + group + " verified");
            } catch (RuntimeException | AssertionError | LinkageError error) {
                error.printStackTrace();
                problems.add(group + " " + error + " " + error.getStackTrace()[0]);
            }
        }
        require(problems.isEmpty(), problems.toString());
    }

    private boolean industrialIron() {
        var input = new SingleRecipeInput(stack("tfc:metal/ingot/wrought_iron", 1));
        var name = id("create:industrial_iron_block_from_ingots_iron_stonecutting");
        var recipe = level.getRecipeManager().byKey(name).orElseThrow().value();
        var ingredient = recipe.getIngredients().getFirst();
        say("B1 stonecutting " + name + " accepts=" + ingredient.test(input.item())
            + " inputs=" + java.util.Arrays.toString(ingredient.getItems()) + " display="
            + recipe.getResultItem(level.registryAccess()));
        for (var holder : level.getRecipeManager().getRecipesFor(RecipeType.STONECUTTING, input, level)) {
            var out = holder.value().assemble(input, level.registryAccess());
            if (!out.is(stack("create:industrial_iron_block", 1).getItem())) continue;
            say("B1 cut " + holder.id() + " wrought=1 result=" + out + " costForFour=" + (4 + out.getCount()-1)/out.getCount());
            return true;
        }
        return false;
    }

    private void entry() {
        String ee = "electroenergetics:", prefix = ee + "crafting/";
        String alloy = "create:andesite_alloy", shaft = "create:shaft", copper = "create:copper_sheet";
        String spool = ee + "copper_wire_spool", wire = ee + "copper_wire", conn = ee + "connector";
        String iron = "tfc:metal/sheet/wrought_iron", steel = "tfc:metal/sheet/steel";
        String casing = "create:copper_casing", tank = "create:fluid_tank", electrode = "immersiveengineering:graphite_electrode";
        boolean ironAvailable = industrialIron();
        String industrial = "create:industrial_iron_block";
        craft(prefix + "magnet_block", 3, ee + "magnet", 4,
            "", industrial, "", industrial, alloy, industrial, "", industrial, "");
        craft(prefix + "commutator", 3, ee + "commutator", 1,
            alloy, shaft, alloy, copper, shaft, copper, alloy, shaft, alloy);
        craft(prefix + "copper_wire_spool", 3, spool, 1, "", wire, "", wire, ee + "empty_spool", wire, "", wire, "");
        craft(prefix + "alternator_rotor", 3, ee + "alternator_rotor", 1, spool, alloy, spool, alloy, shaft, alloy, spool, alloy, spool);
        craft(prefix + "alternator_brushes", 3, ee + "alternator_brushes", 1,
            "", conn, "", shaft, ee + "commutator", "tfc:metal/rod/wrought_iron", "", conn, "");
        craft(prefix + "stator", 2, ee + "stator", 1, alloy, iron, ee + "magnet", iron, alloy, iron);
        craft("destroy_extras:survival/metallurgical_processor", 3, "destroy_extras:metallurgical_processor", 1,
            steel, casing, steel, casing, "create:electron_tube", casing, steel, casing, steel);
        craft("destroy_extras:survival/membrane_electrolyzer", 3, "destroy_extras:membrane_electrolyzer", 1,
            electrode, conn, electrode, casing, "create:electron_tube", casing, electrode, electrode, electrode);
        craft("destroy_extras:survival/etching_bath", 3, "destroy_extras:etching_bath", 1,
            copper, copper, copper, tank, casing, tank, copper, copper, copper);
        var blank = level.getRecipeManager().byKey(id("ee_extras:l1_board_blank")).orElseThrow().value();
        require(blank.getIngredients().size() == 2 && blank.getIngredients().get(0).test(stack("immersiveengineering:fiberboard", 1))
            && blank.getIngredients().get(1).test(stack(copper, 1))
            && blank.getResultItem(level.registryAccess()).is(stack("ee_extras:l1_board_blank", 1).getItem()), "L1 input");
        say("B1 L1 fiberboard+copper_sheet");
        require(ironAvailable, "industrial iron unavailable from wrought iron");
    }

    private double batteryVoltage(BlockPos pos) {
        return DevicesSavedData.load(level).getDevice(pos.east(2), CreativeBatteryDevice.class).voltage;
    }

    private CreativeMotorBlockEntity motor(BlockPos pos) {
        return (CreativeMotorBlockEntity) level.getBlockEntity(pos.west(4));
    }

    private void alternator(BlockPos pos) {
        var rotor = pos.west(3);
        level.setBlockAndUpdate(pos, DestroyExtras.METALLURGY_BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(pos.west(4), AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.EAST));
        level.setBlockAndUpdate(rotor, CEEBlocks.ALTERNATOR_ROTOR.getDefaultState()
            .setValue(BlockStateProperties.AXIS, Direction.Axis.X));
        for (var dir : List.of(Direction.UP, Direction.DOWN, Direction.NORTH))
            level.setBlockAndUpdate(rotor.relative(dir), CEEBlocks.STATOR.getDefaultState()
                .setValue(StatorBlock.FACING, dir.getOpposite()).setValue(StatorBlock.ROLL, true));
        level.setBlockAndUpdate(pos.west(2), CEEBlocks.ALTERNATOR_BRUSHES.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.EAST));
        for (int node = 0; node < 2; node++) M13Test.wire(level, pos.west(2), node, pos, node);
        motor(pos).generatedSpeed.setValue(56);
    }

    private void powerReading(MetallurgicalProcessorBlockEntity p, int rpm) {
        var device = p.device();
        String result = "B1 rotor rpm=" + motor(p.getBlockPos()).getSpeed() + " id=" + p.recipeId()
            + " V=" + device.measuredVoltage() + " I=" + device.measuredCurrent() + " progress=" + p.progress;
        say(result);
        require(Math.abs(motor(p.getBlockPos()).getSpeed()) == rpm && p.progress > 0 && device.hasWorkingPower(), result);
    }
}
