package ee.extras.devtest;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import ee.extras.pcb.PcbCircuitDevice;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Сравнивает реальные сохранённые поля платы; эталоны переживают новый процесс сервера. */
final class PcbLifecycleTest {
    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pcbprotection").requires(s -> s.hasPermission(2))
                .then(Commands.literal("load")
                        .then(Commands.argument("a", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 31))
                                .then(Commands.argument("b", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 31))
                                        .then(Commands.argument("ohms", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(.01, 1e9))
                                                .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                                    var source = c.getSource();
                                                    var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                                    var device = DevicesSavedData.load(source.getLevel()).getDevice(pos, PcbCircuitDevice.class);
                                                    require(device != null, "нет платы " + pos);
                                                    var tag = new CompoundTag();
                                                    device.write(tag);
                                                    var load = new CompoundTag();
                                                    load.putString("Kind", "RESISTOR");
                                                    load.putInt("A", com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "a"));
                                                    load.putInt("B", com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "b"));
                                                    load.putDouble("Ohms", com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "ohms"));
                                                    load.putDouble("Threshold", 1);
                                                    var parts = tag.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
                                                    int count = parts.size();
                                                    parts.add(load);
                                                    device.read(tag);
                                                    var actual = new CompoundTag();
                                                    device.write(actual);
                                                    var restored = actual.getList("Circuit", net.minecraft.nbt.Tag.TAG_COMPOUND);
                                                    require(restored.size() == count + 1, "нагрузка не принята");
                                                    var last = restored.getCompound(count);
                                                    require(last.getString("Kind").equals("RESISTOR") && last.getInt("A") == load.getInt("A")
                                                            && last.getInt("B") == load.getInt("B") && last.getDouble("Ohms") == load.getDouble("Ohms"),
                                                            "нагрузка отличается после чтения");
                                                    success(source, "Добавлена реальная резистивная ветвь EE: " + load);
                                                    return 1;
                                                }))))))
                .then(Commands.literal("power")
                        .then(Commands.argument("volts", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 240))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                    var source = c.getSource();
                                    var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                    int volts = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "volts");
                                    var battery = DevicesSavedData.load(source.getLevel()).getDevice(pos,
                                            com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice.class);
                                    require(battery != null, "нет источника " + pos);
                                    var entity = (com.simibubi.create.foundation.blockEntity.SmartBlockEntity) source.getLevel().getBlockEntity(pos);
                                    entity.getBehaviour(com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE).setValue(volts * 1000);
                                    battery.voltage = volts;
                                    battery.acFrequency = 0;
                                    success(source, "Физический источник " + pos + ": Volts=" + volts);
                                    return 1;
                                }))))
                .then(Commands.literal("short")
                        .then(Commands.argument("a", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 31))
                                .then(Commands.argument("b", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 31))
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                            var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                            DevTest.wire(c.getSource().getLevel(), pos,
                                                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "a"), pos,
                                                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "b"));
                                            success(c.getSource(), "Внешний медный провод замкнул контакты " + pos);
                                            return 1;
                                        })))))
                .then(Commands.literal("state")
                        .then(Commands.argument("burnt", BoolArgumentType.bool())
                                .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                    var source = c.getSource();
                                    var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                    var device = DevicesSavedData.load(source.getLevel()).getDevice(pos, PcbCircuitDevice.class);
                                    require(device != null, "нет платы " + pos);
                                    var tag = new CompoundTag();
                                    device.write(tag);
                                    require(tag.getBoolean("Burnt") == BoolArgumentType.getBool(c, "burnt"),
                                            "защита платы " + pos + ": " + tag);
                                    require(Double.isFinite(tag.getDouble("Watts")), "нечисловая мощность");
                                    success(source, "Защита " + pos + ": Burnt=" + (tag.getBoolean("Burnt") ? 1 : 0)
                                            + ", Watts=" + tag.getDouble("Watts") + ", Meter=" + tag.getDouble("Meter"));
                                    return 1;
                                })))));
        dispatcher.register(Commands.literal("pcblifecycle").requires(s -> s.hasPermission(2))
                .then(Commands.literal("tickets")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                            var source = c.getSource();
                            var pos = BlockPosArgument.getBlockPos(c, "pos");
                            var manager = source.getLevel().getChunkSource().chunkMap.getDistanceManager();
                            long chunk = net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                            String ticket = PcbModulesTest.call(net.minecraft.server.level.DistanceManager.class,
                                    manager, "getTicketDebugString", chunk);
                            success(source, "Заявки чанка " + pos.toShortString() + ": " + ticket
                                    + ", Loaded=" + (source.getLevel().hasChunkAt(pos) ? 1 : 0)
                                    + ", BlockTicking=" + (manager.inBlockTickingRange(chunk) ? 1 : 0));
                            return 1;
                        })))
                .then(Commands.literal("chunk")
                        .then(Commands.argument("loaded", BoolArgumentType.bool())
                                .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                    var pos = BlockPosArgument.getBlockPos(c, "pos");
                                    boolean expected = BoolArgumentType.getBool(c, "loaded");
                                    require(c.getSource().getLevel().hasChunkAt(pos) == expected,
                                            "состояние чанка " + pos + ", ожидалось loaded=" + expected);
                                    success(c.getSource(), "Чанк " + pos.toShortString() + ": Loaded=" + (expected ? 1 : 0));
                                    return 1;
                                }))))
                .then(Commands.literal("remember")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("key", StringArgumentType.word())
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                                            var source = c.getSource();
                                            var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                            String key = StringArgumentType.getString(c, "key");
                                            var actual = snapshot(source, pos);
                                            require(actual.contains(key), "нет поля " + key);
                                            var saved = new CompoundTag();
                                            saved.putIntArray("Position", new int[]{pos.getX(), pos.getY(), pos.getZ()});
                                            saved.putString("Dimension", source.getLevel().dimension().location().toString());
                                            saved.putString("Key", key);
                                            saved.put("Value", actual.get(key).copy());
                                            source.getServer().getCommandStorage().set(id(StringArgumentType.getString(c, "id")), saved);
                                            success(source, "Эталон " + StringArgumentType.getString(c, "id") + " сохранён: " + key + ", Saved=1");
                                            return 1;
                                        })))))
                .then(Commands.literal("same")
                        .then(Commands.argument("id", StringArgumentType.word()).executes(c -> {
                            var source = c.getSource();
                            String name = StringArgumentType.getString(c, "id");
                            var saved = source.getServer().getCommandStorage().get(id(name));
                            int[] coordinates = saved.getIntArray("Position");
                            require(coordinates.length == 3, "нет эталона " + name);
                            require(source.getLevel().dimension().location().toString().equals(saved.getString("Dimension")),
                                    "другое измерение для " + name);
                            String key = saved.getString("Key");
                            var actual = snapshot(source, new BlockPos(coordinates[0], coordinates[1], coordinates[2]));
                            require(actual.contains(key) && actual.get(key).equals(saved.get("Value")),
                                    name + ": " + key + " изменилось: " + actual.get(key) + ", эталон " + saved.get("Value"));
                            success(source, "Эталон " + name + " совпал: " + key + ", Equal=1");
                            return 1;
                        }))));
    }

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath("pcb_lifecycle", name);
    }

    private static CompoundTag snapshot(CommandSourceStack source, BlockPos pos) {
        var level = source.getLevel();
        require(level.hasChunkAt(pos), "плата не загружена " + pos);
        var device = DevicesSavedData.load(level).getDevice(pos, PcbCircuitDevice.class);
        require(device != null, "нет платы " + pos);
        var result = new CompoundTag();
        device.write(result);
        require(!result.getBoolean("Burnt"), "плата сгорела " + pos);
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("PCB_LIFECYCLE_FAIL: " + message);
    }

    private static void success(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal("PCB_LIFECYCLE_OK: " + message), false);
    }
}
