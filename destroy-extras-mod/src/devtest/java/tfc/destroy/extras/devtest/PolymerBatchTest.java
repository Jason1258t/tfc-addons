package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;
import static tfc.destroy.extras.devtest.PolymerStartTest.*;
import static tfc.destroy.extras.devtest.ScrapCraftTest.require;
import static tfc.destroy.extras.devtest.ScrapCraftTest.stack;

import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyItems;
import petrolpark.mc.destroy.chemistry.legacy.LegacyReaction;
import petrolpark.mc.destroy.core.chemistry.vat.VatSideFluidCapability;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.metallurgy.MetallurgyStatus;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** Один новый мир. После границы пятого яруса только фактические выходы машин. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class PolymerBatchTest {
    private static final BlockPos PROCESSOR = new BlockPos(22, -49, 8);
    private static final BlockPos BATTERY = PROCESSOR.east(2);
    private static final ResourceLocation RECIPE = DestroyExtras.rl("industry/polymer_start");
    private static final List<String> STEPS = List.of("build", "short", "feed", "power", "transfer", "inject", "wire", "balance");

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industrybatch").requires(s -> s.hasPermission(2));
        for (String step : STEPS) root.then(Commands.literal(step).executes(c -> run(c.getSource(), step)));
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack src, String step) {
        try {
            var level = src.getLevel();
            var storage = level.getServer().getCommandStorage();
            var id = DestroyExtras.rl("test/polymer_batch");
            var state = storage.get(id).copy();
            require(state.getInt("Step") == STEPS.indexOf(step), "порядок " + step);
            var machine = (MetallurgicalProcessorBlockEntity) level.getBlockEntity(PROCESSOR);
            var recipe = (MetallurgyRecipe) level.getRecipeManager().byKey(RECIPE).orElseThrow().value();
            var vat = chamber(level, VAT, step.equals("build"));
            String detail = switch (step) {
                case "build" -> {
                    require(level.isEmptyBlock(PROCESSOR) && level.isEmptyBlock(ScrapCraftTest.TABLE), "занято");
                    level.setBlockAndUpdate(ScrapCraftTest.TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
                    M13Test.install(level, PROCESSOR);
                    ((MetallurgicalProcessorBlockEntity) level.getBlockEntity(PROCESSOR)).setAutomationEnabled(true);
                    var producers = LegacyReaction.REACTIONS.entrySet().stream().filter(e -> e.getValue().containsProduct(AIBN))
                        .map(e -> e.getKey()).toList();
                    var batches = level.getRecipeManager().getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get()).stream()
                        .filter(r -> r.value().getFluidResults().stream().anyMatch(f -> f.has(petrolpark.mc.destroy.DestroyDataComponents.MIXTURE)
                            && amount(f, AIBN) > 0)).map(r -> r.id()).toList();
                    require(batches.equals(List.of(RECIPE)) && producers.size() == 1, "источники " + producers + batches);
                    yield "vatSources=" + producers + " batchSources=" + batches;
                }
                case "short" -> {
                    var gas = output(level, "crude_oil", 4, 1000);
                    var water = new FluidStack(Fluids.WATER, 250);
                    require(quantity(vat, AIBN) == 0 && quantity(vat, ETHENE) == 0 && count(level) == 0, "непустой чан");
                    var input = recipe.getFluidIngredients().getFirst();
                    var reagent = recipe.getFluidIngredients().getLast();
                    require(input.test(gas) && !input.test(water) && reagent.test(water) && !reagent.test(gas)
                        && !input.test(gas.copyWithAmount(99)) && !reagent.test(water.copyWithAmount(249)), "границы");
                    var items = level.getCapability(Capabilities.ItemHandler.BLOCK, PROCESSOR, WEST);
                    require(items.insertItem(0, stack("destroy:calcium_carbide", 1), false).isEmpty()
                        && items.insertItem(1, stack("tfc:powder/saltpeter", 1), false).isEmpty(), "предметы");
                    var main = level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESSOR, WEST);
                    require(main.fill(gas.split(99), EXECUTE) == 99
                        && level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESSOR, NORTH).fill(water, EXECUTE) == 250,
                        "баки");
                    // Оставшийся 1 мБ для завершения загрузки берём из тех же 1000 мБ.
                    state.put("Reserve", gas.save(level.registryAccess()));
                    yield "gas=99 water=250 reserve=" + gas.getAmount();
                }
                case "feed" -> {
                    var gas = FluidStack.parseOptional(level.registryAccess(), state.getCompound("Reserve"));
                    require(gas.getAmount() == 901 && machine.input.getFluidAmount() == 99 && machine.reagent.getFluidAmount() == 250
                        && machine.progress == 0 && machine.batches == 0 && machine.output.isEmpty()
                        && machine.secondaryOutput.isEmpty() && machine.items.getStackInSlot(0).getCount() == 1
                        && machine.items.getStackInSlot(1).getCount() == 1, "расход до полной партии");
                    var before = sourceVoltage(level);
                    require(Double.isFinite(before), "нет источника EE " + BATTERY);
                    require(level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESSOR, WEST).fill(gas.split(1), EXECUTE) == 1, "долив");
                    state.put("Reserve", gas.save(level.registryAccess()));
                    // Как в RecoveryTest.load, задаём номинал после инициализации блоков и загрузки.
                    M13Test.power(level, BATTERY, 600);
                    yield "shortRejected=1 reserve=" + gas.getAmount() + " etheneIn=" + amount(machine.input.getFluid(), ETHENE)
                        + " sourceBefore=" + before + " sourceSet=" + sourceVoltage(level);
                }
                case "power" -> {
                    var device = machine.device();
                    double volts = device == null ? Double.NaN : device.measuredVoltage();
                    double amps = device == null ? Double.NaN : device.measuredCurrent();
                    String reading = "source=" + sourceVoltage(level) + " V=" + volts + " A=" + amps
                        + " progress=" + machine.progress + " batches=" + machine.batches + " " + machine.status()
                        + " " + machine.recipeId() + " gas=" + machine.input.getFluidAmount()
                        + " water=" + machine.reagent.getFluidAmount() + " east=" + machine.output.getFluidAmount()
                        + " south=" + machine.secondaryOutput.getFluidAmount();
                    require(RECIPE.equals(machine.recipeId()) && machine.status() == MetallurgyStatus.RUNNING
                        && machine.progress > 0 && machine.batches == 0 && Math.abs(volts - 600) < 1
                        && Math.abs(amps - 8) < .2, reading);
                    yield reading;
                }
                case "transfer" -> {
                    var east = level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESSOR, EAST);
                    var south = level.getCapability(Capabilities.FluidHandler.BLOCK, PROCESSOR, SOUTH);
                    var starter = east.drain(8000, EXECUTE);
                    var gas = south.drain(8000, EXECUTE);
                    empty(machine);
                    require(starter.getAmount() == 250 && gas.getAmount() == 100
                        && Math.abs(amount(starter, AIBN) - 1) < .001 && amount(gas, AIBN) == 0
                        && Math.abs(amount(gas, ETHENE) - 10) < .001 && amount(starter, ETHENE) == 0, "раздельный выход");
                    for (var product : List.of(starter, gas)) for (var input : recipe.getFluidIngredients())
                        require(!input.ingredient().test(product), "петля возврата");
                    // Стенка передаёт содержимое своего буфера контроллеру только на серверном тике.
                    fill(level, starter);
                    var pending = buffer(level);
                    require(pending.getAmount() == 250 && Math.abs(amount(pending, AIBN) - 1) < .001,
                        "буфер первой порции " + pending.getAmount());
                    state.put("South", gas.save(level.registryAccess()));
                    state.putLong("PortTick", level.getGameTime());
                    yield "east=250 south=100 returnRejected=4 buffered=250 tick=" + level.getGameTime();
                }
                case "inject" -> {
                    var reading = afterTransfer(level, state.getLong("PortTick"));
                    require(Math.abs(quantity(vat, AIBN) - 1) < .02 && quantity(vat, ETHENE) == 0 && count(level) == 0,
                        "первая порция " + reading);
                    var gas = FluidStack.parseOptional(level.registryAccess(), state.getCompound("South"));
                    require(gas.getAmount() == 100 && Math.abs(amount(gas, ETHENE) - 10) < .001
                        && amount(gas, AIBN) == 0, "сохранённый выход " + gas.getAmount());
                    fill(level, gas);
                    var pending = buffer(level);
                    double supplied = amount(pending, ETHENE);
                    require(pending.getAmount() == 100 && Math.abs(supplied - 10) < .02,
                        "буфер второй порции " + pending.getAmount() + " ethene=" + supplied);
                    state.remove("South");
                    state.putLong("PortTick", level.getGameTime());
                    yield reading + " buffered=100 supplied=" + supplied;
                }
                case "wire" -> {
                    // После тика часть второго выхода уже может быть в предметах PE.
                    var reading = afterTransfer(level, state.getLong("PortTick"));
                    int n = count(level);
                    double a = quantity(vat, AIBN), e = quantity(vat, ETHENE);
                    require(!state.contains("South") && n > 0 && e >= 0 && n * 3 + e <= 10.02
                        && a > 0 && a <= 1.02, reading);
                    var grid = new ArrayList<ItemStack>();
                    for (int i = 0; i < 9; i++) grid.add(i == 4 ? takePolymer(level) : stack("electroenergetics:copper_wire", 1));
                    var wire = new ScrapCraftTest(level, m -> {}).takeCraft(ResourceLocation.parse("electroenergetics:crafting/insulated_wire"),
                        grid, "electroenergetics:insulated_wire", 8);
                    require(count(level) == n - 1, "расход PE");
                    state.putInt("PE", n);
                    state.put("Wire", wire.save(level.registryAccess()));
                    yield reading + " used=1 wire=" + wire.getCount() + " left=" + count(level);
                }
                case "balance" -> {
                    empty(machine);
                    var wire = ItemStack.parseOptional(level.registryAccess(), state.getCompound("Wire"));
                    int reserve = FluidStack.parseOptional(level.registryAccess(), state.getCompound("Reserve")).getAmount();
                    double e = quantity(vat, ETHENE);
                    require(count(level) + 1 == state.getInt("PE") && (count(level) + 1) * 3 + e <= 10.02
                        && reserve == 900 && wire.getCount() == 8 && wire.is(stack("electroenergetics:insulated_wire", 1).getItem()),
                        "повторная выдача");
                    yield "batches=1 processor=empty reserve=" + reserve + " PEleft=" + count(level)
                        + " wire=8 ethene=" + e + " aibn=" + quantity(vat, AIBN);
                }
                default -> throw new IllegalStateException(step);
            };
            state.putInt("Step", STEPS.indexOf(step) + 1);
            storage.set(id, state);
            src.sendSystemMessage(Component.literal("PE1252 " + step + " " + detail + " passed=1"));
            return 1;
        } catch (Exception | LinkageError error) {
            src.sendFailure(Component.literal("PE1252 ASSERTFAIL " + step + " " + error + " " + error.getStackTrace()[0]));
            return 0;
        }
    }

    private static FluidStack buffer(ServerLevel level) {
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, VAT.north(2), NORTH);
        require(port instanceof VatSideFluidCapability, "нет входного порта чана");
        return ((VatSideFluidCapability) port).getInput().getFluidInTank(0);
    }

    private static String afterTransfer(ServerLevel level, long sent) {
        long tick = level.getGameTime();
        require(sent > 0 && tick > sent, "нет тика переноса sent=" + sent + " tick=" + tick);
        var vat = chamber(level, VAT, false);
        int pending = buffer(level).getAmount();
        String reading = "sent=" + sent + " tick=" + tick + " pending=" + pending
            + " liquid=" + vat.getLiquidTankContents().getAmount() + " gas=" + vat.getGasTankContents().getAmount()
            + " aibn=" + quantity(vat, AIBN) + " ethene=" + quantity(vat, ETHENE) + " PE=" + count(level);
        require(pending == 0, reading);
        return reading;
    }

    private static double sourceVoltage(ServerLevel level) {
        var battery = DevicesSavedData.load(level).getDevice(BATTERY, CreativeBatteryDevice.class);
        return battery == null ? Double.NaN : battery.voltage;
    }

    private static void empty(MetallurgicalProcessorBlockEntity p) {
        require(p.batches == 1 && p.progress == 0 && p.input.isEmpty() && p.reagent.isEmpty()
            && p.output.isEmpty() && p.secondaryOutput.isEmpty(), "баланс баков");
        for (int i = 0; i < 5; i++) require(p.items.getStackInSlot(i).isEmpty(), "слот " + i);
    }

    private static int count(ServerLevel level) {
        var inv = chamber(level, VAT, false).inventory;
        int n = 0;
        for (int i = 0; i < inv.getSlots(); i++) if (inv.getStackInSlot(i).is(DestroyItems.POLYETHENE.get()))
            n += inv.getStackInSlot(i).getCount();
        return n;
    }

    private static ItemStack takePolymer(ServerLevel level) {
        var inv = chamber(level, VAT, false).inventory;
        for (int i = 0; i < inv.getSlots(); i++) if (inv.getStackInSlot(i).is(DestroyItems.POLYETHENE.get())) {
            var piece = inv.extractItem(i, 1, false);
            require(piece.getCount() == 1 && piece.is(DestroyItems.POLYETHENE.get()), "отбор");
            return piece;
        }
        throw new IllegalStateException("нет PE");
    }
}
