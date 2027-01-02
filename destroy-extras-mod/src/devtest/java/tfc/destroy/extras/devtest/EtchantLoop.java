package tfc.destroy.extras.devtest;

import static net.minecraft.core.Direction.*;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Съёмный участок стенда. Замыкает ванну и M13 трубами, без перекачки из кода. */
final class EtchantLoop {
    private final ServerLevel level;
    private final BlockPos bath, processor;
    private final BlockPos feedPump, returnPump, waterPump;

    EtchantLoop(ServerLevel level, BlockPos bath, BlockPos processor) {
        this.level = level;
        this.bath = bath;
        this.processor = processor;
        feedPump = processor.west().south(4).above(2);
        returnPump = processor.east().south(4).above(2);
        waterPump = bath.east(3);
    }

    BlockPos dose() { return bath.east(4); }
    BlockPos reserve() { return bath.south(4); }
    BlockPos copper() { return bath.south(4).east(3); }

    BlockPos chlorine() { return processor.north(4); }
    BlockPos newCopper() { return processor.south(3); }

    void tank(BlockPos pos) {
        vacant(pos);
        level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.getDefaultState());
    }

    void supply() {
        tank(chlorine());
        pipe(processor.north());
        pipe(processor.north(3));
        pump(processor.north(2), SOUTH, WEST);
    }

    void assemble() {
        check(bath.equals(processor.south(10).above(3)), "layout");
        for (var pos : List.of(dose(), reserve(), copper(), newCopper())) tank(pos);
        // Линии выше южного медного выхода, чтобы боковые трубы не подключались к его баку.
        for (var direction : List.of(WEST, EAST)) {
            var end = processor.relative(direction);
            pipe(end);
            pipe(end.above());
            for (int i = 0; i <= 7; i++) if (i != 4) pipe(end.above(2).south(i));
        }
        // Западный патрубок не должен подключиться к старому тестовому источнику M13.
        var source = processor.west(2);
        check(level.getBlockEntity(source) instanceof TestSourceBlockEntity be && be.tank.isEmpty(), "test source");
        level.removeBlock(source, false);
        pipe(processor.west().south(7).above());
        for (int i = 7; i <= 10; i++) pipe(processor.west().south(i));
        pipe(bath.north(3).east());
        for (int i = 1; i <= 3; i++) pipe(bath.north(i));
        pipe(processor.south(2));
        pump(processor.south(), SOUTH, UP);
        pump(feedPump, NORTH, WEST);
        pump(returnPump, SOUTH, EAST);
    }

    void connectWater() {
        // Отработку четвёртой платы оставляем на измерение. Снимаем только привод пустой линии.
        running(feedPump);
        running(returnPump);
        running(processor.south());
        level.removeBlock(feedPump.west().south(), false);
        pipe(bath.east());
        pipe(bath.east(2));
        pump(waterPump, WEST, SOUTH);
    }

    void verifyDrives() {
        check(speed(feedPump) == 0, "waste drive still running");
        running(returnPump);
        running(waterPump);
        running(bath.below(2));
    }

    private float speed(BlockPos pos) {
        return ((PumpBlockEntity) level.getBlockEntity(pos)).getSpeed();
    }

    private void running(BlockPos pos) {
        check(Math.abs(speed(pos)) == 128, "drive " + pos + " rpm=" + speed(pos));
    }

    private void vacant(BlockPos pos) {
        check(level.isLoaded(pos) && level.isEmptyBlock(pos), "occupied " + pos);
    }

    private void pipe(BlockPos pos) {
        vacant(pos);
        var pipe = AllBlocks.FLUID_PIPE.get();
        level.setBlockAndUpdate(pos, pipe.updateBlockState(pipe.defaultBlockState(), NORTH, null, level, pos));
    }

    private void pump(BlockPos pos, Direction flow, Direction side) {
        var gear = pos.relative(side);
        var motor = gear.relative(flow.getOpposite());
        for (var site : List.of(pos, gear, motor)) vacant(site);
        level.setBlockAndUpdate(pos, AllBlocks.MECHANICAL_PUMP.getDefaultState()
            .setValue(BlockStateProperties.FACING, flow));
        level.setBlockAndUpdate(gear, AllBlocks.COGWHEEL.getDefaultState()
            .setValue(BlockStateProperties.AXIS, flow.getAxis()));
        level.setBlockAndUpdate(motor, AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, flow));
        ((CreativeMotorBlockEntity) level.getBlockEntity(motor)).generatedSpeed.setValue(128);
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("loop " + detail);
    }
}
