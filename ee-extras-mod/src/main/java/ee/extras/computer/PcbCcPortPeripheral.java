package ee.extras.computer;

import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.IArguments;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.lua.MethodResult;
import dan200.computercraft.api.peripheral.IDynamicPeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.PeripheralType;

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
            return java.util.Objects.equals(p.be.pcbPos, be.pcbPos);
        }
        return false;
    }

    /* ---------- IDynamicPeripheral ---------- */

    @Override
    public String[] getMethodNames() {
        return METHODS;
    }

    @Override
    public MethodResult callMethod(dan200.computercraft.api.peripheral.IComputerAccess computer,
            ILuaContext context, int ordinal, IArguments args) throws LuaException {
        String method = args.getString(0);
        if ("read".equals(method)) {
            String module = args.getString(1);
            String reg = args.getString(2);
            int index = args.getInt(3);
            return MethodResult.of(readBus(module, reg, index));
        }
        if ("write".equals(method)) {
            String module = args.getString(1);
            String reg = args.getString(2);
            int index = args.getInt(3);
            int value = args.getInt(4);
            writeBus(module, reg, index, value);
            return MethodResult.of();
        }
        throw new LuaException("Неизвестный метод порта: " + method);
    }

    /* ---------- Шина (делегирование в устройство платы) ---------- */

    private int readBus(String module, String reg, int index) {
        if (be == null || be.device == null) return 0;
        // ОЗУ — прямой доступ к массиву платы (readBusReg возвращает 0 для ram, см. #575).
        if ("ram".equals(module) && "[]".equals(reg)) {
            return be.device.ramReadDirect(index);
        }
        return be.device.readBusRegByName(module, reg, index);
    }

    private void writeBus(String module, String reg, int index, int value) {
        if (be == null || be.device == null) return;
        if ("ram".equals(module) && "[]".equals(reg)) {
            be.device.ramWriteDirect(index, value);
            return;
        }
        be.device.writeBusRegByName(module, reg, index, value);
    }
}
