package tfc.destroy.extras.devtest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.simibubi.create.content.kinetics.fan.EncasedFanBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.saw.SawBlock;
import com.simibubi.create.content.kinetics.saw.SawBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlock;
import com.simibubi.create.content.processing.recipe.StandardProcessingRecipe;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinOperatingBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;
import java.util.ArrayList;
import java.util.List;
import net.dries007.tfc.common.recipes.CastingRecipe;
import net.dries007.tfc.common.recipes.HeatingRecipe;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.wrapper.RecipeWrapper;
import petrolpark.mc.destroy.DestroyBlocks;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.content.processing.dynamo.DynamoBlock;
import petrolpark.mc.destroy.content.processing.glassblowing.BlowpipeBlockEntity;
import petrolpark.mc.destroy.content.processing.glassblowing.BlowpipeItem;
import petrolpark.mc.destroy.content.processing.glassblowing.GlassblowingRecipe;

/** Одноразовая площадка в пустом плоском мире. Только команды шага, без подмены рецептов и таймеров. */
final class GlassDynamoTest {
    private static final String PREFIX = "destroy_extras:industry/";
    private static final String BORAX = "tfc:ore/borax", LIME = "tfc:powder/lime", SILICA = "destroy:silica";
    private static final String IRON = "tfc:metal/ingot/wrought_iron", SHEET = "tfc:metal/sheet/wrought_iron";
    private static final String COPPER = "tfc:metal/ingot/copper", ALLOY = "create:andesite_alloy";
    private static final String SODIUM = "destroy:oxidized_sodium_ingot", COAL = "minecraft:charcoal";
    private static final String GLASS = "borosilicate_glass", SODA = GLASS + "_from_sodium";
    private static final String CYLINDER = "destroy:glassblowing/measuring_cylinder";
    private static final String FIBER = "destroy:carbon_fiber", CARBIDE = "destroy:calcium_carbide";
    private static final BlockPos WHEELS = new BlockPos(6, -45, 6), PRESS = WHEELS.east(8), ALLOY_MIX = PRESS.east(8);
    private static final BlockPos MIX = WHEELS.south(9), NA = PRESS.south(9), ARC = ALLOY_MIX.south(9);
    private static final BlockPos SAW = ARC.east(10);
    private static final BlockPos PIPE = MIX.south(9), COLD = NA.south(9), TABLE = ARC.south(9);
    // После девятой порции пресс может сразу упаковать волокна. Собираем по три с каждого.
    private static final List<BlockPos> PRESSES = List.of(PRESS, PRESS.east(16), PRESS.east(22));
    private final ServerLevel level;
    private final FakePlayer player;
    private final StringBuilder trace = new StringBuilder();

    static void commands(RegisterCommandsEvent event) {
        var root = Commands.literal("industryglass").requires(source -> source.hasPermission(2));
        for (String stage : List.of("rig", "audit", "feed", "mix", "blow", "supply", "melt", "draw", "reverse", "cylinder", "forge", "stock", "saw", "drive", "arc", "carbide")) {
            root.then(Commands.literal(stage).executes(ctx -> {
                var source = ctx.getSource();
                var test = new GlassDynamoTest(source.getLevel());
                try {
                    test.run(stage);
                    source.sendSuccess(() -> Component.literal("A " + stage + test.trace + " passed=1"), false);
                    return 1;
                } catch (Exception e) {
                    source.sendFailure(Component.literal("A ERROR " + stage + test.trace + " " + e
                        + " at " + e.getStackTrace()[0] + " cause=" + e.getCause()));
                    return 0;
                }
            }));
        }
        event.getDispatcher().register(root);
    }

    private GlassDynamoTest(ServerLevel level) {
        this.level = level;
        player = FakePlayerFactory.getMinecraft(level);
    }

    private void run(String stage) throws ReflectiveOperationException {
        switch (stage) {
            case "rig" -> rig();
            case "audit" -> audit();
            case "feed" -> feed();
            case "mix" -> mix();
            case "arc" -> arc();
            case "blow" -> blow();
            case "supply" -> supply();
            case "melt" -> melt();
            case "draw" -> draw(true);
            case "reverse" -> reverse();
            case "cylinder" -> cylinder();
            case "forge" -> forge();
            case "stock" -> stock(false);
            case "saw" -> saw();
            case "drive" -> drive();
            case "carbide" -> carbide();
            default -> throw new IllegalArgumentException(stage);
        }
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }

    private void log(String message) {
        trace.append(' ').append(message);
    }

    private static ItemStack item(String id, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow(
            () -> new IllegalArgumentException(id)), count);
    }

    private static ItemStack item(String id) { return item(id, 1); }

    private Recipe<?> recipe(String id) {
        return level.getRecipeManager().byKey(ResourceLocation.parse(id)).orElseThrow(
            () -> new IllegalStateException("missing=" + id)).value();
    }

    private void place(BlockPos pos, BlockState state) {
        require(level.isLoaded(pos) && level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos, state),
            "site=" + pos + " actual=" + level.getBlockState(pos));
    }

    private void placeItem(BlockPos pos, ItemStack stack) {
        var state = ((BlockItem) stack.getItem()).getBlock().defaultBlockState();
        place(pos, state);
        state.getBlock().setPlacedBy(level, pos, state, player, stack);
        stack.shrink(1);
    }

    private void motor(BlockPos pos, Direction facing, int speed) {
        place(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, facing));
        ((CreativeMotorBlockEntity) level.getBlockEntity(pos)).generatedSpeed.setValue(speed);
    }

    private void basinSite(BlockPos pos, String fuel) {
        if (fuel != null) {
            var fire = pos.below();
            place(fire, AllBlocks.BLAZE_BURNER.getDefaultState()
                .setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.SMOULDERING));
            require(BlazeBurnerBlock.tryInsert(level.getBlockState(fire), level, fire, item(fuel), false, false, false)
                .getResult().consumesAction(), "fuel=" + fuel);
        }
        place(pos, AllBlocks.BASIN.getDefaultState().setValue(BasinBlock.FACING, Direction.DOWN));
    }

    private void mixer(BlockPos pos, String fuel) {
        basinSite(pos, fuel);
        var head = pos.above(2);
        place(head, AllBlocks.MECHANICAL_MIXER.getDefaultState());
        place(head.east(), AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        motor(head.east().above(), Direction.DOWN, 128);
    }

    private BasinBlockEntity basin(BlockPos pos) { return (BasinBlockEntity)level.getBlockEntity(pos); }

    private void insert(BlockPos pos, ItemStack... inputs) {
        var b = basin(pos);
        require(b.isEmpty(), "dirty=" + pos);
        for (var input : inputs)
            require(ItemHandlerHelper.insertItemStacked(b.inputInventory, input, false).isEmpty(), "rejected=" + input);
        b.notifyChangeOfContents();
    }

    // Читаем защищённый выбор самого оператора, включая shapeless, печь и приоритеты Create.
    private void selected(BlockPos pos, String expected) throws ReflectiveOperationException {
        var operator = (BasinOperatingBlockEntity) level.getBlockEntity(pos.above(2));
        var lookup = BasinOperatingBlockEntity.class.getDeclaredMethod("getMatchingRecipes");
        lookup.setAccessible(true);
        var matches = (List<?>) lookup.invoke(operator);
        var names = level.getRecipeManager().getRecipes().stream().filter(h -> matches.contains(h.value()))
            .map(h -> h.id().toString()).toList();
        log("matches=" + names + " heat=" + BasinBlockEntity.getHeatLevelOf(level.getBlockState(pos.below())) + " rpm=" + operator.getSpeed());
        require(expected == null ? matches.isEmpty() : matches.size() == 1 && matches.getFirst() == recipe(expected),
            "expected=" + expected + " actual=" + matches);
    }

    private void probe(BlockPos pos, String id, boolean expected, ItemStack... inputs) {
        insert(pos, inputs);
        var b = basin(pos);
        boolean actual = BasinRecipe.match(b, recipe(id));
        require(actual == expected, "probe=" + id + " actual=" + actual + " heat=" + BasinBlockEntity.getHeatLevelOf(level.getBlockState(pos.below())));
        b.inputInventory.clearContent();
        require(b.isEmpty(), "probe output");
    }

    private List<String> craftingIds(List<ItemStack> grid) {
        var input = CraftingInput.of(3, 3, grid);
        return level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level).stream()
            .map(h -> h.id().toString()).sorted().toList();
    }

    private void craftMatches(String expected, List<ItemStack> grid) {
        var ids = craftingIds(grid);
        log("grid=" + ids);
        require(ids.equals(expected == null ? List.of() : List.of(expected)), "craft=" + expected);
    }

    private ItemStack craft(String output, int count, List<ItemStack> grid) {
        var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, TABLE));
        for (int i = 0; i < grid.size(); i++) menu.getSlot(i + 1).set(grid.get(i));
        var slot = menu.getSlot(0);
        var result = slot.remove(64);
        require(result.is(item(output).getItem()) && result.getCount() == count, "craft " + output + " got=" + result);
        slot.onTake(player, result);
        for (int i = 0; i <= 9; i++) require(menu.getSlot(i).getItem().isEmpty(), "craft remainder=" + i);
        return result;
    }

    private void singletonTag(String tag, String member) {
        var key = TagKey.create(Registries.ITEM, ResourceLocation.parse(tag));
        var values = BuiltInRegistries.ITEM.getTagOrEmpty(key);
        var iterator = values.iterator();
        require(iterator.hasNext() && iterator.next().value() == item(member).getItem() && !iterator.hasNext(), tag);
        log(tag + "=" + member);
    }

    private void audit() {
        singletonTag("c:raw_materials/iron", "minecraft:raw_iron");
        singletonTag("c:raw_materials/borax", "destroy:borax");
        singletonTag("c:dusts/lime", "destroy:quicklime");
        singletonTag("c:dusts/silica", SILICA);
        var casting = (CastingRecipe)recipe("tfc:casting/wrought_iron_ingot");
        var cost = casting.getFluidIngredient();
        var sheet = HeatingRecipe.getRecipe(item(SHEET)).assembleFluid(item(SHEET));
        require(cost.amount() == 100 && casting.getResultItem().is(item(IRON).getItem())
            && sheet.getAmount() == 200 && cost.ingredient().test(sheet), "iron cost");
        log("wrought=100 sheet=200");
        for (var id : List.of(PREFIX + GLASS, PREFIX + SODA, PREFIX + "dynamo", PREFIX + "calcium_carbide",
                PREFIX + "carbon_fiber", CYLINDER, "destroy:compacting/diamond", "destroy:compacting/carbon_fiber",
                "destroy:mixing/" + GLASS, "destroy:mixing/" + SODA, "destroy:crafting/dynamo",
                "destroy:arc_furnace/calcium_carbide", "destroy:crushing/quartz")) recipe(id);
        log("loaded=13");
        String diamond = "destroy:compacting/diamond";
        probe(PRESS, diamond, true, item("destroy:nanodiamonds", 5), item("destroy:borax"));
        probe(PRESS, diamond, false, item("destroy:nanodiamonds", 5), item(BORAX));
        probe(PRESS, diamond, false, item("destroy:nanodiamonds", 4), item("destroy:borax"));
        probe(MIX, diamond, false, item("destroy:nanodiamonds", 5), item("destroy:borax"));
        require(recipe(diamond).getResultItem(level.registryAccess()).is(net.minecraft.world.item.Items.DIAMOND), diamond);
        log("diamond=5+destroy:borax@superheated rejected=tfc_borax,4,heated");
        probe(PRESS, "destroy:compacting/carbon_fiber", true, item("destroy:polyacrylonitrile"));
        probe(MIX, PREFIX + "carbon_fiber", false, item("tfc:burlap_cloth"), item("tfc:powder/graphite"));
    }

    private void rig() {
        forge();
        for (var side : List.of(Direction.EAST, Direction.WEST)) {
            var pos = WHEELS.relative(side);
            place(pos, AllBlocks.CRUSHING_WHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
            motor(pos.north(), Direction.SOUTH, side == Direction.EAST ? 128 : -128);
        }
        place(WHEELS.below(2), Blocks.STONE.defaultBlockState());
        mixer(MIX, COAL);
        mixer(NA, COAL);
        basinSite(COLD, null);
    }

    private void forge() {
        place(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
        for (int x = -3; x <= 3; x++) for (int z = -2; z <= 2; z++)
            place(SAW.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        place(SAW, AllBlocks.MECHANICAL_SAW.getDefaultState().setValue(SawBlock.FACING, Direction.UP)
            .setValue(SawBlock.AXIS_ALONG_FIRST_COORDINATE, false));
        motor(SAW.north(), Direction.SOUTH, 128);
        for (var pos : PRESSES) {
            basinSite(pos, "create:blaze_cake");
            place(pos.above(2), AllBlocks.MECHANICAL_PRESS.getDefaultState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
            motor(pos.above(2).north(), Direction.SOUTH, 128);
        }
        mixer(ALLOY_MIX, null);
        basinSite(ARC, null);
        log("fixtures=motors,burners");
    }

    // Короткое продолжение в свежем мире. Производим только известковую партию.
    private void supply() {
        var wheels = (CrushingWheelControllerBlockEntity)level.getBlockEntity(WHEELS);
        require(wheels.inventory.insertItem(0, item("tfc_ie_addon:mineral/quartz_shard", 3), false).isEmpty(), "shards");
        log("shards=3");
    }

    private void melt() {
        var powder = drops(WHEELS, SILICA, 3, 6);
        insert(MIX, powder.split(3), item(LIME), item(BORAX));
        log("silicaUsed=3 spareSilica=" + powder.getCount());
    }

    private void feed() throws ReflectiveOperationException {
        var wheels = (CrushingWheelControllerBlockEntity)level.getBlockEntity(WHEELS);
        require(wheels != null && wheels.crushingspeed > 0
            && level.getBlockState(WHEELS).getValue(BlockStateProperties.FACING) == Direction.DOWN,
            "wheels=" + level.getBlockState(WHEELS));
        require(wheels.inventory.insertItem(0, item("tfc_ie_addon:mineral/quartz_shard", 6), false).isEmpty(), "shards");
        var selected = wheels.findRecipe().orElseThrow().id();
        var wrapper = new RecipeWrapper(wheels.inventory);
        RecipeType<StandardProcessingRecipe<RecipeWrapper>> type = AllRecipeTypes.CRUSHING.getType();
        var crushing = level.getRecipeManager().getAllRecipesFor(type).stream()
            .filter(h -> h.value().matches(wrapper, level)).map(h -> h.id()).toList();
        log("shards=6 crushing=" + crushing + " selected=" + selected);
        require(selected.toString().equals("destroy:crushing/quartz") && crushing.equals(List.of(selected)), "quartz");

        stock(true);
    }

    private void stock(boolean auditIron) throws ReflectiveOperationException {
        for (var pos : PRESSES) {
            insert(pos, item("tfc:burlap_cloth", 3), item("tfc:powder/graphite", 3));
            selected(pos, PREFIX + "carbon_fiber");
        }
        var nuggets = auditIron ? checkIron() : craft("minecraft:iron_nugget", 9, List.of(item(IRON)));
        insert(ALLOY_MIX, item("tfc:rock/loose/andesite", 5), nuggets.split(5));
        selected(ALLOY_MIX, "create:mixing/andesite_alloy");
        log("ironIn=100 ironNuggets=9 spareNuggets=" + nuggets.getCount());
    }

    private ItemStack checkIron() {
        // Один слиток цинка имеет два рецепта 1×1. Проверяем всю выдачу для кованого железа.
        var iron = List.of(item(IRON));
        var input = CraftingInput.of(1, 1, iron);
        var matches = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level);
        var ids = matches.stream().map(h -> h.id().toString()).sorted().toList();
        log("iron=" + ids);
        require(ids.equals(List.of("kubejs:crafting/iron_nugget_from_wrought_iron", "minecraft:iron_nugget")),
            "unexpected iron recipe");
        // TFC-IE и KubeJS дают один и тот же результат. Сравниваем и компоненты, и остатки.
        var expected = item("minecraft:iron_nugget", 9);
        for (var holder : matches) {
            var output = holder.value().assemble(input, level.registryAccess());
            require(ItemStack.matches(expected, output)
                && holder.value().getRemainingItems(input).stream().allMatch(ItemStack::isEmpty),
                "competing iron output=" + holder.id() + " " + output);
        }
        var nuggets = craft("minecraft:iron_nugget", 9, iron);
        require(ItemStack.matches(expected, nuggets), "different crafted nuggets");
        log("ironRecipes=2 distinctOutputs=1 remainder=0");
        return nuggets;
    }

    private ItemStack take(BlockPos pos, String id, int count) {
        var b = basin(pos);
        var result = b.getOutputInventory().extractItem(0, 64, false);
        require(result.is(item(id).getItem()) && result.getCount() == count && b.isEmpty(),
            "wanted=" + id + "*" + count + " actual=" + result + " in=" + b.inputInventory.getStackInSlot(0)
                + " rpm=" + ((KineticBlockEntity)level.getBlockEntity(pos.above(2))).getSpeed());
        return result;
    }

    private ItemStack drops(BlockPos pos, String id, int min, int max) {
        var entities = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3, 4, 3));
        var collected = ItemStack.EMPTY;
        for (var entity : entities) {
            var stack = entity.getItem();
            require(stack.is(item(id).getItem()), "unexpected drop=" + stack);
            if (collected.isEmpty()) collected = stack.copy();
            else collected.grow(stack.getCount());
            entity.discard();
        }
        require(collected.getCount() >= min && collected.getCount() <= max, "drops=" + collected);
        return collected;
    }

    private void mix() throws ReflectiveOperationException {
        var powder = drops(WHEELS, SILICA, 6, 12);
        log("silica=" + powder.getCount());
        for (var name : List.of(GLASS, SODA)) {
            var pos = name.equals(GLASS) ? MIX : NA;
            var fourth = name.equals(GLASS) ? LIME : SODIUM;
            var original = name.equals(GLASS) ? "destroy:quicklime" : SODIUM;
            probe(pos, "destroy:mixing/" + name, true, item(SILICA, 3), item(original), item("destroy:borax"));
            probe(COLD, PREFIX + name, false, item(SILICA, 3), item(fourth), item(BORAX));
            probe(pos, PREFIX + name, false, item(SILICA, 2), item(fourth), item(BORAX));
            probe(pos, PREFIX + name, false, item(SILICA, 3), item(BORAX));
            probe(pos, PREFIX + name, false, item(SILICA, 3), item(fourth));
            insert(pos, powder.split(3), item(fourth), item(BORAX));
            selected(pos, PREFIX + name);
        }
        log("legacyGlass=2 rejected=cold,2silica,noFourth,noBorax spareSilica=" + powder.getCount());
    }

    private void saw() throws ReflectiveOperationException {
        var saw = (SawBlockEntity)level.getBlockEntity(SAW);
        // Образец для фильтра — копия результата из RecipeManager, в инвентари он не попадает.
        var filter = saw.getBehaviour(FilteringBehaviour.TYPE);
        var icon = recipe("create:cutting/andesite_alloy").getResultItem(level.registryAccess()).copyWithCount(1);
        require(icon.is(item("create:shaft").getItem()) && filter.setFilter(icon) && saw.inventory.isEmpty(), "saw filter");
        require(level.getEntitiesOfClass(ItemEntity.class, new AABB(SAW).inflate(3, 4, 3)).isEmpty(), "saw drops before");
        log("filter=create:shaft before=0");
        var out = basin(ALLOY_MIX).getOutputInventory();
        var input = out.extractItem(0, 1, false);
        require(input.is(item(ALLOY).getItem()) && out.getStackInSlot(0).getCount() == 4, "alloy yield");
        require(Math.abs(saw.getSpeed()) == 128 && saw.inventory.insertItem(0, input, false).isEmpty(),
            "saw rpm=" + saw.getSpeed());
        // Список самой пилы учитывает камнерезные рецепты и сборку по операциям.
        var lookup = SawBlockEntity.class.getDeclaredMethod("getRecipes");
        lookup.setAccessible(true);
        var recipes = (List<?>)lookup.invoke(saw);
        var ids = recipes.stream().map(h -> ((net.minecraft.world.item.crafting.RecipeHolder<?>)h).id().toString()).toList();
        log("alloy=5 saw=" + ids + " rpm=" + saw.getSpeed());
        require(ids.equals(List.of("create:cutting/andesite_alloy")), "saw recipes");
    }

    private void drive() throws ReflectiveOperationException {
        var alloy = take(ALLOY_MIX, ALLOY, 4);
        var shafts = drops(SAW, "create:shaft", 6, 6);
        log("shafts=" + shafts.getCount());
        var grid = new ArrayList<>(List.of(alloy.split(1), shafts.split(1), alloy.split(1), item(COPPER),
            item("minecraft:raw_iron"), item(COPPER), alloy.split(1), item(COAL), alloy.split(1)));
        craftMatches("destroy:crafting/dynamo", grid);
        for (String invalid : List.of("tfc:ore/normal_hematite", "minecraft:iron_ingot", "tfc:metal/ingot/zinc")) {
            grid.set(4, item(invalid));
            craftMatches(null, grid);
        }
        grid.set(4, ItemStack.EMPTY);
        craftMatches(null, grid);
        grid.set(4, item(IRON));
        craftMatches(PREFIX + "dynamo", grid);
        var dynamo = craft("destroy:dynamo", 1, grid);
        log("dynamo=1 centerFe=100 totalFeIn=200 alloy=5 spareShaft=" + shafts.getCount());
        placeItem(ARC.above(2), dynamo);
        motor(ARC.above(3), Direction.DOWN, 128);
        insert(ARC, item(COAL), item(LIME));
        selected(ARC, null);
    }

    private void arc() throws ReflectiveOperationException {
        var b = basin(ARC);
        var dynamo = ARC.above(2);
        var drive = (KineticBlockEntity)level.getBlockEntity(dynamo);
        require(Math.abs(drive.getSpeed()) == 128 && !level.getBlockState(dynamo).getValue(DynamoBlock.ARC_FURNACE)
            && b.getOutputInventory().isEmpty(), "drive or lid");
        selected(ARC, null);
        var charcoal = b.inputInventory.extractItem(0, 64, false);
        var lime = b.inputInventory.extractItem(1, 64, false);
        require(charcoal.is(item(COAL).getItem()) && lime.is(item(LIME).getItem())
            && charcoal.getCount() == 1 && lime.getCount() == 1 && b.isEmpty(), "lost inputs without lid");
        log("noLid=1+1->0");
        var grid = new ArrayList<ItemStack>();
        for (var pos : PRESSES) {
            var fiber = take(pos, FIBER, 3);
            for (int i = 0; i < 3; i++) grid.add(fiber.split(1));
        }
        craftMatches("destroy:crafting/carbon_fiber_block", grid);
        var block = craft("destroy:carbon_fiber_block", 1, grid);
        placeItem(ARC.above(), block);
        require(level.getBlockState(dynamo).getValue(DynamoBlock.ARC_FURNACE)
            && DestroyBlocks.ARC_FURNACE_LID.has(level.getBlockState(ARC.above())), "lid conversion");
        log("fiber=9 lid=1");
        probe(ARC, "destroy:arc_furnace/calcium_carbide", true, item(COAL), item("destroy:quicklime"));
        probe(ARC, PREFIX + "calcium_carbide", false, item(COAL), item("tfc:powder/flux"));
        probe(ARC, PREFIX + "calcium_carbide", false, item("tfc:ore/lignite"), item(LIME));
        probe(ARC, PREFIX + "calcium_carbide", false, item(LIME));
        insert(ARC, charcoal, lime);
        selected(ARC, PREFIX + "calcium_carbide");
        log("legacyCarbide=1 rejected=flux,lignite,noCharcoal");
    }

    private int glass(BlockPos pos) {
        var b = basin(pos);
        var out = b.getTanks().getSecond().getCapability();
        require(b.inputInventory.isEmpty() && b.getOutputInventory().isEmpty() && b.inputTank.isEmpty(), "glass inputs remain");
        int total = 0;
        for (int i = 0; i < out.getTanks(); i++) {
            var stack = out.getFluidInTank(i);
            if (stack.isEmpty()) continue;
            require(BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString().equals("destroy:molten_borosilicate_glass"),
                "unexpected fluid=" + stack);
            total += stack.getAmount();
        }
        return total;
    }

    private void blow() {
        log("glass=" + glass(MIX) + " sodium=" + glass(NA));
        require(glass(MIX) == 1000 && glass(NA) == 1000, "glass yield");
        // Контроль исходной горизонтальной сетки Destroy и IE без забора результата.
        var horizontal = craftingIds(List.of(item(SHEET), item(SHEET), item(SHEET),
            ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, item(SHEET), item(SHEET), item(SHEET)));
        log("horizontal=" + horizontal);
        require(horizontal.contains("destroy:crafting/blowpipe") && !horizontal.contains(PREFIX + "blowpipe"), "old pipe");
        draw(false);
    }

    private void draw(boolean reverseFirst) {
        require(glass(MIX) == 1000, "glass yield");
        var vertical = new ArrayList<ItemStack>();
        for (int i = 0; i < 3; i++) {
            vertical.add(item(SHEET));
            vertical.add(ItemStack.EMPTY);
            vertical.add(item(SHEET));
        }
        craftMatches(PREFIX + "blowpipe", vertical);
        var pipe = craft("destroy:blowpipe", 1, vertical);
        var tool = (BlowpipeItem)pipe.getItem();
        var cylinder = (GlassblowingRecipe)recipe(CYLINDER);
        var required = cylinder.getFluidIngredients().getFirst();
        require(required.amount() == 250, "dose");
        // Эквивалент выбора формы в клиенте. Бак, прогресс и выдачу заполняет только Destroy.
        pipe.set(DestroyDataComponents.BLOWPIPE_RECIPE, ResourceLocation.parse(CYLINDER));
        pipe.set(DestroyDataComponents.BLOWPIPE_REQUIRED_FLUID, required);
        if (!reverseFirst)
            require(tool.tryDrainFromBlock(level, COLD, Direction.UP, pipe, required) == InteractionResult.FAIL, "empty basin");
        player.setItemInHand(InteractionHand.MAIN_HAND, pipe);
        var hit = new BlockHitResult(Vec3.atCenterOf(MIX), Direction.UP, MIX, false);
        var use = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
        require(tool.useOn(use).consumesAction(), "draw");
        if (!reverseFirst) require(tool.useOn(use) == InteractionResult.PASS, "repeat");
        var fluid = pipe.getOrDefault(DestroyDataComponents.BLOWPIPE_TANK, FluidStack.EMPTY);
        require(required.test(fluid) && fluid.getAmount() == 250 && glass(MIX) == 750, "pipe=" + fluid);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        for (int x = -2; x <= 3; x++) for (int z = -2; z <= 2; z++)
            place(PIPE.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        // Ограничитель за выходом трубки удерживает готовый предмет в зоне сбора.
        for (int z = -2; z <= 2; z++) place(PIPE.offset(3, 0, z), Blocks.STONE.defaultBlockState());
        var state = tool.getBlock().defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST);
        place(PIPE, state);
        state.getBlock().setPlacedBy(level, PIPE, state, player, pipe);
        pipe.shrink(1);
        var placed = (BlowpipeBlockEntity)level.getBlockEntity(PIPE);
        require(placed.getRecipe() == cylinder && placed.progress == 0 && placed.getFluid().getAmount() == 250, "pipe placement");
        place(PIPE.west(2), AllBlocks.ENCASED_FAN.getDefaultState().setValue(BlockStateProperties.FACING, Direction.EAST));
        motor(PIPE.west(3), Direction.EAST, reverseFirst ? -128 : 128);
        log("pipeFe=1200 dose=250 remaining=750" + (reverseFirst ? "" : " rejected=empty,repeat") + " progress=0");
    }

    private void checkFan(boolean pushing) {
        var fan = (EncasedFanBlockEntity)level.getBlockEntity(PIPE.west(2));
        var air = fan.getAirCurrent();
        log("fan=" + fan.getSpeed() + " direction=" + air.direction + " pushing=" + air.pushing + " distance=" + air.maxDistance);
        require(Math.abs(fan.getSpeed()) == 128 && air.direction == Direction.EAST
            && air.pushing == pushing && air.maxDistance > 1, "fan");
    }

    private void reverse() {
        checkFan(false);
        var pipe = (BlowpipeBlockEntity)level.getBlockEntity(PIPE);
        require(pipe.progress == 0 && pipe.getFluid().getAmount() == 250, "suction");
        log("progress=0 tank=250");
        ((CreativeMotorBlockEntity)level.getBlockEntity(PIPE.west(3))).generatedSpeed.setValue(128);
    }

    private void cylinder() {
        var pipe = (BlowpipeBlockEntity)level.getBlockEntity(PIPE);
        checkFan(true);
        log("progress=" + pipe.progress + " tank=" + pipe.getFluid().getAmount());
        require(pipe.getFluid().isEmpty() && pipe.progress == 0 && glass(MIX) == 750, "blowing");
        drops(PIPE, "destroy:measuring_cylinder", 1, 1);
        log("destroy:measuring_cylinder=1");
    }

    private void carbide() {
        take(ARC, CARBIDE, 1);
        log("destroy:calcium_carbide=1 remainder=0");
    }
}
