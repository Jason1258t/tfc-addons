package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;

/** Проверка production-ветвления физического входа отдельно от игрового мира. */
public final class PcbSensorKindCheck {
    private PcbSensorKindCheck() {}

    public static void main(String[] args) {
        check(Kind.TEMPERATURE_SENSOR, true, false);
        check(Kind.ROTATION_SENSOR, false, true);
        check(Kind.LIGHT_SENSOR, false, false);
        check(Kind.L3_TEMPERATURE_SENSOR, true, false);
        check(Kind.L3_ROTATION_SENSOR, false, true);
        check(Kind.L3_LIGHT_SENSOR, false, false);
        System.out.println("PCB sensor input dispatch: 6/6");
    }

    private static void check(Kind kind, boolean temperature, boolean rotation) {
        if (!kind.sensor() || PcbSensor.temperatureKind(kind) != temperature || PcbSensor.rotationKind(kind) != rotation) {
            throw new AssertionError("Неверный вход датчика " + kind);
        }
    }
}
