package ee.extras.computer;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.IArguments;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.lua.MethodResult;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IDynamicPeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.PeripheralType;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.IdentityHashMap;

/** Периферия CC: Tweaked для порта платы EE. Делегирует чтение/запись шинных регистров
 * устройству платы (PcbCircuitDevice). Энергия только на чтение — порт не является
 * источником или приёмником энергии. Все операции шинного доступа потребляют бюджет
 * операций VM платы L3. */
public final class PcbCcPortPeripheral implements IPeripheral, IDynamicPeripheral {
    private static final PeripheralType TYPE = PeripheralType.ofType("cc_port");
    private static final String[] METHODS = {"read", "write"};

    private final PcbCcPortBlockEntity be;

    public PcbCcPortPeripheral(PcbCcPortBlockEntity be) {
        this.be = be;
    }

    /* ---------- IPeripheral ---------- */

    @Override
    public String getType() {
        return TYPE.getPrimaryType();
    }

    @Override
    public boolean equals(IPeripheral other) {
        if (other == this) return true;
        if (other == null) return false;
        if (other instanceof PcbCcPortPeripheral p) {
            return p.be == be;
        }
        return false;
    }

    /* ---------- IDynamicPeripheral ---------- */

    /** Компьютеры, к которым в данный момент прикреплён порт с маркерами привязки (идентификационное отображение). */
    private final IdentityHashMap<IComputerAccess, Object> attached = new IdentityHashMap<>();

    @Override
    public String[] getMethodNames() {
        return METHODS.clone();
    }

    @Override
    public void attach(IComputerAccess computer) {
        synchronized (attached) {
            attached.put(computer, new Object());
        }
    }

    @Override
    public void detach(IComputerAccess computer) {
        synchronized (attached) {
            attached.remove(computer);
        }
    }

    @Override
    public MethodResult callMethod(IComputerAccess computer, ILuaContext context, int ordinal, IArguments args)
            throws LuaException {
        // Аргументы копируются до передачи задачи в основной поток VM.
        final String module;
        final String reg;
        final int index;
        final int value;
        if (ordinal == 0) {
            if (args.count() != 3) {
                throw new LuaException("Неверное число аргументов метода read: " + args.count());
            }
            module = args.getString(0);
            reg = args.getString(1);
            index = args.getInt(2);
            value = 0;
        } else if (ordinal == 1) {
            if (args.count() != 4) {
                throw new LuaException("Неверное число аргументов метода write: " + args.count());
            }
            module = args.getString(0);
            reg = args.getString(1);
            index = args.getInt(2);
            value = args.getInt(3);
        } else {
            throw new LuaException("Неизвестный метод порта (порядковый номер " + ordinal + ")");
        }

        final Object token;
        synchronized (attached) {
            token = attached.get(computer);
            if (token == null) {
                throw new LuaException("Компьютер не прикреплён к порту платы");
            }
        }
        return context.executeMainThreadTask(() -> {
            // Порт должен быть прикреплён к компьютеру с тем же маркером привязки, а блок-сущность — жива и загружена.
            synchronized (attached) {
                if (attached.get(computer) != token) {
                    throw new LuaException("Компьютер не прикреплён к порту платы");
                }
            }
            final Level level = be.getLevel();
            final BlockPos pos = be.getBlockPos();
            if (level == null || be.isRemoved() || !level.isLoaded(pos) || level.getBlockEntity(pos) != be) {
                throw new LuaException("Блок-сущность порта выгружена или не загружена");
            }
            try {
                be.refreshDevice(level, pos);
                if (be.device == null) {
                    throw new LuaException("Порт не подключён к устройству платы");
                }
                if (ordinal == 0) {
                    return new Object[]{be.device.ccRead(module, reg, index)};
                }
                be.device.ccWrite(module, reg, index, value);
                return new Object[0];
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new LuaException("Ошибка доступа к шине платы: " + e.getMessage());
            }
        });
    }
}
