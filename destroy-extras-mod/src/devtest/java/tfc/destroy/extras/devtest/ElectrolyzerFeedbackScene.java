package tfc.destroy.extras.devtest;

import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import net.dries007.tfc.common.fluids.TFCFluids;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.fluids.FluidStack;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.electrolyzer.ElectrolyzerLogic;
import tfc.destroy.extras.electrolyzer.ElectrolyzerStatus;
import tfc.stand.scene.Scene;

/** Все четыре ориентации с настоящим питанием EE; паузы и разборка контролируют остановку эффектов. */
final class ElectrolyzerFeedbackScene {
    private static BlockPos cell;
    private static BlockPos battery;
    private static int pausedBubbles;
    private static int pausedSparks;
    private static int pausedSegments;

    /** В headless Linux нет аудиокарты: null-backend сохраняет настоящий жизненный цикл OpenAL без вывода звука. */
    static void prepareAudio() {
        if (com.sun.jna.Platform.isLinux()) {
            int result = com.sun.jna.Native.load(com.sun.jna.Platform.C_LIBRARY_NAME, NativeEnvironment.class)
                .setenv("ALSOFT_DRIVERS", "null", 1);
            if (result != 0) throw new IllegalStateException("Не удалось включить headless-аудиодрайвер OpenAL");
            System.out.println("ELECTROLYZERFEEDBACKCLIENT NOTE OpenAL null-backend: проверяется цикл, не прослушивание");
        }
    }

    public interface NativeEnvironment extends com.sun.jna.Library {
        int setenv(String key, String value, int overwrite);
    }

    static Scene create(String requested) {
        Scene scene = new Scene(requested);
        NeoForge.EVENT_BUS.addListener(FeedbackProbe::sound);
        NeoForge.EVENT_BUS.addListener(FeedbackProbe::source);
        NeoForge.EVENT_BUS.addListener(FeedbackProbe::streamingSource);
        scene.client("частицы и громкость для измерений", () -> {
            var options = Minecraft.getInstance().options;
            System.out.println("ELECTROLYZERFEEDBACKCLIENT NOTE исходная громкость: общая="
                + options.getSoundSourceVolume(SoundSource.MASTER) + ", блоки=" + options.getSoundSourceVolume(SoundSource.BLOCKS));
            options.particles().set(net.minecraft.client.ParticleStatus.ALL);
            options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1.0);
            options.getSoundSourceOptionInstance(SoundSource.BLOCKS).set(1.0);
        });
        if (requested.endsWith("negative")) {
            scene.client("обнуление измерителей до сборки", FeedbackProbe::reset);
            scene.server("отрицательный контроль без питания", c -> {
                cell = c.at(0, 1, 0);
                build(c.level(), Direction.SOUTH);
            });
            // Первичная регистрация EE выполняется после установки блока и может заменить созданное вручную устройство.
            scene.ticks(10).server("нулевое питание после регистрации EE", c -> voltage(c.level(), 0));
            scene.ticks(10).server("реагент после расчёта нулевого напряжения", c -> feed(c.level()));
            scene.until("синхронизация отрицательного контроля", 300, () -> clientStatus() == ElectrolyzerStatus.WAITING_FOR_POWER);
            scene.ticks(30).client("измеритель отвергает ложное ожидание работы", () -> {
                boolean rejected = false;
                try {
                    requireFeedback();
                } catch (AssertionError expected) {
                    rejected = true;
                    System.out.println("ELECTROLYZERFEEDBACKCLIENT FAIL отрицательный контроль: пузырьки без питания — " + expected.getMessage());
                }
                scene.check("общий positive assert выбросил AssertionError без питания", rejected);
            });
            // Последний кадр должен успеть пройти render-call и запись до закрытия клиента.
            scene.gui(false).camera(0, 2, 0, 4.8, 180, 15).shot("negative-idle").ticks(20);
            return scene;
        }
        scene.ticks(30).client("исходный звуковой профиль", () -> {
            scene.note("до активации: " + FeedbackProbe.audioDescription());
            scene.check("настоящий ресурс OGG доступен", FeedbackProbe.audioAssetReady());
            FeedbackProbe.activeAudioProfile();
        });
        scene.until("полная громкость активного окна", 200, FeedbackProbe::audioReady);
        scene.client("активный звуковой профиль", () -> scene.note("после активации: " + FeedbackProbe.audioDescription()));
        coldAudioPool(scene, "до первой машины");
        Direction[] orientations = requested.endsWith("diagnostic") ? new Direction[] {Direction.SOUTH}
            : new Direction[] {Direction.SOUTH, Direction.WEST, Direction.NORTH, Direction.EAST};
        for (Direction side : orientations) {
            scene.client("обнуление измерителей до сборки " + side, FeedbackProbe::reset);
            scene.server("сборка " + side, c -> {
                cell = c.at(0, 1, 0);
                build(c.level(), side);
            });
            scene.ticks(10).server("нулевое питание после регистрации EE " + side, c -> voltage(c.level(), 0));
            scene.ticks(10).server("реагент после расчёта нулевого напряжения " + side, c -> feed(c.level()));
            scene.until("синхронизация ожидания " + side, 300, () -> clientStatus() == ElectrolyzerStatus.WAITING_FOR_POWER);
            scene.ticks(30).client("без питания эффектов нет", () -> {
                scene.check("без питания нет пузырьков и искр", FeedbackProbe.bubbles == 0 && FeedbackProbe.sparks == 0);
                scene.check("без питания звук не запущен", FeedbackProbe.sounds.isEmpty());
                scene.check("без питания табло погашено", FeedbackProbe.segments == 0);
            });
            scene.gui(false).camera(0, 2, 0, 4.8, side.getOpposite().toYRot(), 15).shot("idle-" + side.getSerializedName());
            scene.server("питание 300 В " + side, c -> voltage(c.level(), 300));
            scene.until("настоящий электролиз " + side, 300, () -> clientStatus() == ElectrolyzerStatus.RUNNING);
            scene.ticks(40).client("звук и частицы " + side, () -> {
                scene.note(FeedbackProbe.audioDescription());
                requireFeedback();
                scene.check("созданы пузырьки " + side, FeedbackProbe.bubbles > 0);
                scene.check("созданы искры " + side, FeedbackProbe.sparks > 0);
                scene.check("отрисованы сегменты табло " + side, FeedbackProbe.segments > 0);
                scene.check("один работающий звуковой цикл " + side,
                    FeedbackProbe.sounds.size() == 1 && FeedbackProbe.sounds.getFirst().getVolume() > 0
                        && Minecraft.getInstance().getSoundManager().isActive(FeedbackProbe.sounds.getFirst()));
                scene.check("декодированный буфер запущен через OpenAL " + side,
                    FeedbackProbe.sources.size() == 1 && FeedbackProbe.sources.contains(FeedbackProbe.sounds.getFirst()));
            });
            scene.shot("active-" + side.getSerializedName());
            if (side == Direction.SOUTH) {
                scene.client("минимум частиц", () -> {
                    Minecraft.getInstance().options.particles().set(net.minecraft.client.ParticleStatus.MINIMAL);
                    pausedSegments = FeedbackProbe.segments;
                });
                scene.ticks(10).client("табло не зависит от частиц", () ->
                    scene.check("табло отрисовывается при минимуме частиц", FeedbackProbe.segments > pausedSegments));
                scene.shot("active-minimal");
                scene.client("вернуть все частицы", () -> Minecraft.getInstance().options.particles().set(net.minecraft.client.ParticleStatus.ALL));
            }
            scene.server("отключение питания " + side, c -> voltage(c.level(), 0));
            scene.until("остановка " + side, 300, () -> clientStatus() == ElectrolyzerStatus.WAITING_FOR_POWER);
            scene.client("замер остановки", () -> { pausedBubbles = FeedbackProbe.bubbles; pausedSparks = FeedbackProbe.sparks; pausedSegments = FeedbackProbe.segments; });
            scene.ticks(30).client("пауза не создаёт эффекты " + side, () -> stopped(scene, side.toString()));
            scene.server("вернуть питание", c -> voltage(c.level(), 300));
            scene.until("возобновление " + side, 300, () -> clientStatus() == ElectrolyzerStatus.RUNNING);
            scene.ticks(10).client("возобновление без второго звука", () -> scene.check("цикл переиспользован " + side, FeedbackProbe.sounds.size() == 1));
            scene.server("снять мембрану", c -> ElectrolyzerRig.state(c.level(), cell).membrane.setStackInSlot(0, ItemStack.EMPTY));
            scene.until("неисправность", 200, () -> clientStatus() == ElectrolyzerStatus.FAULT);
            scene.client("замер неисправности", () -> { pausedBubbles = FeedbackProbe.bubbles; pausedSparks = FeedbackProbe.sparks; pausedSegments = FeedbackProbe.segments; });
            scene.ticks(20).client("нет эффектов без мембраны", () -> stopped(scene, "мембрана " + side));
            scene.server("заблокировать выход", c -> {
                var state = ElectrolyzerRig.state(c.level(), cell);
                state.membrane.setStackInSlot(0, new ItemStack(DestroyExtras.MEMBRANE_ITEM.get()));
                int port = state.recipe().value().ports().indexOf(tfc.destroy.extras.recipe.MembraneElectrolysisRecipe.Port.CATHODE_GAS);
                state.cathodeGas.setFluid(state.recipe().value().products()[port].copyWithAmount(ElectrolyzerLogic.OUTPUT_CAPACITY));
            });
            scene.until("выход переполнен", 200, () -> clientStatus() == ElectrolyzerStatus.BLOCKED_OUTPUT);
            scene.client("замер переполнения", () -> { pausedBubbles = FeedbackProbe.bubbles; pausedSparks = FeedbackProbe.sparks; pausedSegments = FeedbackProbe.segments; });
            scene.ticks(20).client("нет эффектов при переполнении", () -> stopped(scene, "переполнение " + side));
            scene.server("разборка", c -> ((IMultiblockBE<?>) c.level().getBlockEntity(cell)).getHelper().disassemble());
            scene.ticks(30).client("разборка останавливает цикл", () -> {
                scene.note(FeedbackProbe.audioDescription());
                scene.check("собственный цикл остановлен и удалён до очистки стенда " + side, FeedbackProbe.ownSoundsStopped());
            });
            // Сначала проверен собственный цикл. Последующая очистка чужих каналов не может скрыть отказ этой проверки.
            coldAudioPool(scene, "после проверки разборки " + side);
        }
        return scene;
    }

    private static void coldAudioPool(Scene scene, String label) {
        scene.client("изоляция звука " + label, () -> {
            scene.note("пул до изоляции: " + Minecraft.getInstance().getSoundManager().getDebugString());
            FeedbackProbe.isolateAudio();
        });
        scene.until("освобождены каналы " + label, 100, () -> {
            // Снимок проверяется в том же шаге: на следующем кадре окружение вправе запустить новый чужой звук.
            String snapshot = Minecraft.getInstance().getSoundManager().getDebugString();
            boolean ready = FeedbackProbe.coldAudioPool(snapshot);
            if (ready) {
                scene.note("холодный пул: " + snapshot);
                scene.check("холодный пул без статических и потоковых каналов " + label, ready);
            }
            return ready;
        });
    }

    /** Один и тот же критерий для положительной сцены и намеренно непитаемой машины. */
    private static void requireFeedback() {
        if (FeedbackProbe.bubbles <= 0 || FeedbackProbe.sparks <= 0 || FeedbackProbe.segments <= 0
            || FeedbackProbe.sounds.size() != 1 || FeedbackProbe.sounds.getFirst().getVolume() <= 0
            || !Minecraft.getInstance().getSoundManager().isActive(FeedbackProbe.sounds.getFirst())
            || FeedbackProbe.sources.size() != 1 || !FeedbackProbe.sources.contains(FeedbackProbe.sounds.getFirst())) {
            throw new AssertionError("нет полного рабочего сигнала: пузырьки=" + FeedbackProbe.bubbles
                + ", искры=" + FeedbackProbe.sparks + ", сегменты=" + FeedbackProbe.segments + ", циклы=" + FeedbackProbe.sounds.size()
                + ", декодированные источники=" + FeedbackProbe.sources.size());
        }
    }

    private static void stopped(Scene scene, String label) {
        scene.check("частицы остановлены: " + label, pausedBubbles == FeedbackProbe.bubbles && pausedSparks == FeedbackProbe.sparks);
        scene.check("табло погашено: " + label, pausedSegments == FeedbackProbe.segments);
        scene.check("звук молчит: " + label, FeedbackProbe.sounds.stream().allMatch(sound -> sound.getVolume() == 0));
    }

    private static ElectrolyzerStatus clientStatus() {
        var level = Minecraft.getInstance().level;
        if (level != null && cell != null && level.getBlockEntity(cell) instanceof IMultiblockBE<?> be
            && be.getHelper().getState() instanceof ElectrolyzerLogic.State state) return state.status();
        return null;
    }

    private static void build(ServerLevel level, Direction side) {
        // Предыдущая ориентация уже разобрана: убираем оставшийся шаблон, чтобы он не закрывал новую машину.
        for (BlockPos pos : BlockPos.betweenClosed(cell.offset(-3, -1, -3), cell.offset(3, 2, 3)))
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (battery != null) level.setBlock(battery, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        ElectrolyzerRig.place(level, cell, side);
        if (!ElectrolyzerRig.form(level, cell, side)) throw new IllegalStateException("Машина не собрана: " + side);
        // Источник и провода остаются за машиной при любом повороте и не перекрывают табло в кадре.
        battery = cell.relative(side.getOpposite(), 6);
        level.setBlock(battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState(), Block.UPDATE_ALL);
        BlockPos power = ElectrolyzerRig.power(cell, side);
        for (BlockPos pos : new BlockPos[] {battery, power}) {
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof ElectricalDeviceBlock<?> block) block.ensureNodesExist(level, pos, state);
        }
        var infrastructure = InfrastructureSavedData.load(level);
        infrastructure.connect(new InWorldNode(0, battery), new InWorldNode(ProcessPowerDevice.PLUS, power), CEEWireTypes.COPPER.get());
        infrastructure.connect(new InWorldNode(1, battery), new InWorldNode(ProcessPowerDevice.MINUS, power), CEEWireTypes.COPPER.get());
        var state = ElectrolyzerRig.state(level, cell);
        state.membrane.setStackInSlot(0, new ItemStack(DestroyExtras.MEMBRANE_ITEM.get()));
        voltage(level, 0);
    }

    private static void feed(ServerLevel level) {
        // Источник уже рассчитан при 0 В: предыдущие измеренные 300 В не должны включить эффект на один тик.
        ElectrolyzerRig.state(level, cell).input.setFluid(new FluidStack(TFCFluids.SALT_WATER.getSource(), 8000));
    }

    private static void voltage(ServerLevel level, double volts) {
        var device = DevicesSavedData.load(level).getDevice(battery, CreativeBatteryDevice.class);
        if (device == null) throw new IllegalStateException("Источник EE не появился");
        device.voltage = volts;
        device.acFrequency = 0;
        DevicesSavedData.load(level).setDirty();
    }
}
