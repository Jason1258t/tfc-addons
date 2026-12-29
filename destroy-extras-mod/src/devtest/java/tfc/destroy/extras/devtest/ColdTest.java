package tfc.destroy.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import java.util.List;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.dries007.tfc.util.calendar.Calendars;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import tfc.destroy.extras.cold.Refrigerator;
import tfc.destroy.extras.cold.RefrigeratorBlock;
import tfc.destroy.extras.cold.RefrigeratorBlockEntity;

/** Один и тот же холодильник до и после штатного перезапуска одноразового сервера. */
final class ColdTest {
    private static final ResourceLocation SAVE = ResourceLocation.fromNamespaceAndPath(DestroyExtrasTest.MOD_ID, "cold");
    private static final BlockPos POS = new BlockPos(36, -54, 29);
    private static final BlockPos BATTERY = POS.north(3);

    static String stage(ServerLevel level, String stage) {
        var storage = level.getServer().getCommandStorage();
        var data = storage.get(SAVE).copy();
        var clock = Calendars.SERVER;
        long now = clock.getTicks();
        if (stage.equals("setup")) {
            check(level.isEmptyBlock(POS) && level.isEmptyBlock(BATTERY), "occupied");
            level.setBlockAndUpdate(POS, Refrigerator.BLOCK.get().defaultBlockState().setValue(RefrigeratorBlock.FACING, Direction.SOUTH));
            level.setBlockAndUpdate(BATTERY, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            for (var pos : List.of(BATTERY, POS)) {
                var state = level.getBlockState(pos);
                ((ElectricalDeviceBlock<?>) state.getBlock()).ensureNodesExist(level, pos, state);
            }
            power(level, 0);
            for (int i = 0; i < 2; i++) InfrastructureSavedData.load(level).connect(
                new InWorldNode(i, BATTERY), new InWorldNode(i, POS), CEEWireTypes.COPPER.get());
            data.putLong("date", Math.max(0, now - 1000));
        }
        if (!(level.getBlockEntity(POS) instanceof RefrigeratorBlockEntity cabinet))
            throw new IllegalStateException("missing refrigerator");
        var input = level.getCapability(Capabilities.ItemHandler.BLOCK, POS, Direction.UP);
        var output = level.getCapability(Capabilities.ItemHandler.BLOCK, POS, Direction.DOWN);
        check(input != null && output != null && input.getSlots() == 9, "ports");
        long before = data.getLong("date");
        var cheese = food("cheese", before);
        var apple = food("red_apple", before);
        if (stage.equals("setup")) {
            var stone = new ItemStack(Items.STONE);
            var rotten = FoodCapability.setRotten(apple.copy());
            check(!input.insertItem(2, stone, false).isEmpty() && !input.insertItem(2, rotten, false).isEmpty()
                && input.getStackInSlot(2).isEmpty(), "accepted invalid food");
            var player = FakePlayerFactory.getMinecraft(level);
            var menu = cabinet.createMenu(1, player.getInventory(), player);
            check(!menu.getSlot(0).mayPlace(stone) && menu.getSlot(0).mayPlace(apple), "menu filter");
            check(input.insertItem(0, cheese.copy(), true).isEmpty() && output.getStackInSlot(0).isEmpty()
                && input.insertItem(0, cheese.copy(), false).isEmpty()
                && input.insertItem(1, apple.copy(), false).isEmpty(), "food insertion");
            // На пустом сервере часы TFC обычно стоят. Активируем их без перемотки времени.
            clock.setPlayersLoggedOn(true);
        }
        var a = output.getStackInSlot(0);
        var b = output.getStackInSlot(1);
        check(a.is(cheese.getItem()) && b.is(apple.getItem()) && a.getCount() == 1 && b.getCount() == 1, "food count");
        long date = FoodCapability.get(a).getCreationDate();
        check(date >= 0 && date <= now && date == FoodCapability.get(b).getCreationDate(), "food dates " + date + "/" + now);
        long dt = now - data.getLong("tick");
        long saved = date - before;
        String report = "cold=" + now + "," + date + "," + (cabinet.cooling() ? 1 : 0);
        switch (stage) {
            case "setup" -> check(saved == 0 && !cabinet.cooling(), "setup " + report);
            case "start" -> {
                check(dt > 0 && saved == 0 && !cabinet.cooling(), "clock or free cooling " + report);
                power(level, 120);
            }
            case "pause", "check" -> {
                // На включение нагрузки и получение измерений EE допускаем несколько тиков.
                long expected = dt * 3 / 4;
                check(dt >= 12 && cabinet.cooling() && cabinet.device().hasWorkingPower()
                    && saved >= expected - 6 && saved <= expected + 1 && saved < dt,
                    "cooling " + stage + " dt=" + dt + " saved=" + saved + " " + report);
                power(level, 0);
                if (stage.equals("check")) {
                    for (int slot = 0; slot < 2; slot++) {
                        var preview = output.extractItem(slot, 1, true);
                        var removed = output.extractItem(slot, 1, false);
                        check(!preview.isEmpty() && ItemStack.matches(preview, removed)
                            && FoodCapability.get(removed).getCreationDate() == date
                            && output.extractItem(slot, 1, false).isEmpty(), "extraction " + slot);
                    }
                    clock.setPlayersLoggedOn(level.getServer().getPlayerCount() > 0);
                }
            }
            case "save" -> {
                check(dt >= 10 && saved >= 0 && saved <= 4 && !cabinet.cooling(), "power loss " + report);
                clock.setPlayersLoggedOn(level.getServer().getPlayerCount() > 0);
            }
            case "resume" -> {
                check(saved == 0 && !cabinet.cooling(), "loaded dates " + report);
                clock.setPlayersLoggedOn(true);
                power(level, 120);
            }
            default -> throw new IllegalStateException("unknown refrigerator phase " + stage);
        }
        data.putLong("date", date);
        data.putLong("tick", now);
        storage.set(SAVE, data);
        return report;
    }

    private static ItemStack food(String path, long date) {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("tfc:food/" + path));
        var stack = new ItemStack(item);
        check(!stack.isEmpty() && FoodCapability.has(stack), "missing TFC food " + path);
        return FoodCapability.setCreationDate(stack, date);
    }

    private static void power(ServerLevel level, int volts) {
        var devices = DevicesSavedData.load(level);
        var battery = devices.getDevice(BATTERY, CreativeBatteryDevice.class);
        check(battery != null, "missing battery");
        battery.voltage = volts;
        battery.acFrequency = 0;
        devices.setDirty();
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("refrigerator " + reason);
    }
}
