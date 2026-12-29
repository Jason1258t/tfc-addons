package tfc.destroy.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.dries007.tfc.common.component.food.FoodTraits;
import net.dries007.tfc.util.calendar.Calendars;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.network.connection.ConnectionType;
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
        var apple = food("tfc:food/red_apple", before);
        apple.set(DataComponents.CUSTOM_NAME, Component.literal("Cold control"));
        var samples = List.of(food("tfc:food/cheese", before), apple, gouda("aged", before), gouda("vintage", before));
        if (stage.equals("setup")) {
            var player = FakePlayerFactory.getMinecraft(level);
            var menu = cabinet.createMenu(1, player.getInventory(), player);
            for (var rejected : List.of(new ItemStack(Items.STONE), FoodCapability.setRotten(apple.copy()),
                    FoodCapability.setNonDecaying(apple.copy()))) {
                check(!menu.getSlot(0).mayPlace(rejected) && !input.isItemValid(0, rejected)
                    && ItemStack.matches(input.insertItem(0, rejected.copy(), true), rejected)
                    && ItemStack.matches(input.insertItem(0, rejected.copy(), false), rejected)
                    && input.getStackInSlot(0).isEmpty(), "filter " + rejected);
            }
            for (int slot = 0; slot < samples.size(); slot++) {
                var sample = samples.get(slot);
                var offered = detached(level, sample);
                check(menu.getSlot(slot).mayPlace(sample) && input.isItemValid(slot, sample)
                    && input.insertItem(slot, offered, true).isEmpty() && ItemStack.matches(offered, sample)
                    && output.getStackInSlot(slot).isEmpty() && input.insertItem(slot, offered, false).isEmpty()
                    && ItemStack.matches(detached(level, output.getStackInSlot(slot)), sample), "food insertion " + slot);
            }
            // На пустом сервере часы TFC обычно стоят. Активируем их без перемотки времени.
            clock.setPlayersLoggedOn(true);
        }
        check(level.getBlockState(POS).getValue(BlockStateProperties.LIT) == cabinet.cooling(), "lit " + stage);
        long date = FoodCapability.get(detached(level, output.getStackInSlot(0))).getCreationDate();
        check(date >= 0 && date <= now, "food date " + date + "/" + now);
        for (var sample : samples) FoodCapability.setCreationDate(sample, date);
        for (var side : Direction.values()) inspect(level, side, samples);
        inspect(level, null, samples);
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
                    for (int slot = 0; slot < samples.size(); slot++) {
                        var preview = output.extractItem(slot, 1, true);
                        var removed = output.extractItem(slot, 1, false);
                        check(ItemStack.matches(samples.get(slot), preview) && ItemStack.matches(preview, removed)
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
        return stage.equals("check") ? report + " aged=PASS vintage=PASS extract=PASS" : report;
    }

    private static void inspect(ServerLevel level, Direction side, List<ItemStack> samples) {
        var port = level.getCapability(Capabilities.ItemHandler.BLOCK, POS, side);
        check(port != null && port.getSlots() == 9, "port " + side);
        for (int slot = 0; slot < port.getSlots(); slot++) {
            String where = side + " slot " + slot;
            check(port.getSlotLimit(slot) > 0, "limit " + where);
            if (slot >= samples.size()) {
                check(port.getStackInSlot(slot).isEmpty() && port.extractItem(slot, 1, true).isEmpty()
                    && port.insertItem(slot, samples.get(2).copy(), true).isEmpty()
                    && port.getStackInSlot(slot).isEmpty(), "free " + where);
                continue;
            }
            var expected = samples.get(slot);
            var read = detached(level, port.getStackInSlot(slot));
            var food = FoodCapability.get(read);
            check(food != null && !food.isRotten() && ItemStack.matches(expected, read)
                && food.getRottenDate() == FoodCapability.get(expected).getRottenDate(), "quality " + where);
            if (slot == 2 || slot == 3) {
                // Проверяем ту же форму среза, которую принимает CheeseSlice.quality в Frontier.
                var components = ((CompoundTag) read.save(level.registryAccess())).getCompound("components");
                var data = components.getCompound("tfc:food");
                var traits = data.getList("traits", Tag.TAG_STRING);
                check(components.size() == 1 && data.size() == 2 && data.contains("creation_date", Tag.TAG_LONG)
                    && data.getLong("creation_date") == food.getCreationDate() && traits.size() == 1
                    && traits.getString(0).equals(slot == 2 ? "firmalife:aged" : "firmalife:vintage"), "slice " + where);
            }
            // Одна и та же гауда с разной выдержкой не должна складываться.
            if (slot == 2) {
                var vintage = samples.get(3);
                check(ItemStack.matches(vintage, port.insertItem(slot, vintage.copy(), true)), "mixed " + where);
            }
            check(ItemStack.matches(expected, port.extractItem(slot, 1, true))
                && ItemStack.matches(expected, detached(level, port.getStackInSlot(slot))), "preview " + where);
        }
    }

    // Как KitchenReadiness.detached у Frontier. Обычная копия разделяет FoodComponent с оригиналом.
    private static ItemStack detached(ServerLevel level, ItemStack stack) {
        check(!stack.isEmpty(), "missing sample");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buffer, stack);
            return ItemStack.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    private static ItemStack gouda(String age, long date) {
        var trait = FoodTraits.REGISTRY.getHolderOrThrow(ResourceKey.create(FoodTraits.KEY,
            ResourceLocation.fromNamespaceAndPath("firmalife", age)));
        var stack = FoodCapability.applyTrait(food("firmalife:food/gouda", date), trait);
        check(FoodCapability.hasTrait(stack, trait) && FoodCapability.get(stack).getTraits().size() == 1,
            "missing gouda trait " + age);
        // applyTrait пересчитывает возраст. Только в эталоне задаём общую исходную дату.
        return FoodCapability.setCreationDate(stack, date);
    }

    private static ItemStack food(String path, long date) {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(path));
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
