package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import java.util.List;

/** Actual v9 topology normalization and scoped VM contract fixture, without a world. */
public final class PcbExternalLabelCheck {
    private static void check(boolean yes, String message) { if (!yes) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        check(PcbTopology.VERSION==9 && PcbModules.ALL.length==56 && PcbModules.ALL[55].kind()==Kind.L3_EXTERNAL_LABEL,
            "append-only slot55");
        var golden = List.of("RESISTOR", "RELAY", "BUTTON", "SWITCH", "LAMP", "REDSTONE_IN", "REDSTONE_OUT", "CAPACITOR", "DIODE", "FUSE", "VOLTMETER", "AMMETER", "TRANSISTOR", "LED", "RHEOSTAT", "POTENTIOMETER", "MECHANICAL_TIMER", "CLOCK", "LED_PANEL", "LED_STRIP", "LATCHING_RELAY", "THREE_POSITION_SWITCH", "COMPARATOR", "D_FLIP_FLOP", "COUNTER", "REGISTER", "DECODER", "ONBOARD_TRANSFORMER", "STEP_UP_TRANSFORMER", "BRIDGE_RECTIFIER", "VOLTAGE_REGULATOR", "TEMPERATURE_SENSOR", "LIGHT_SENSOR", "ROTATION_SENSOR", "OPTOCOUPLER", "CONNECTOR_8", "ROTARY_KNOB", "BUZZER", "SEVEN_SEGMENT", "LOGIC_GATES", "CREATE_INTERFACE", "L3_CPU", "L3_RAM", "L3_KEYBOARD", "L3_DISPLAY", "L3_TIMER", "L3_EEPROM", "L3_BUTTON", "L3_KNOB", "L3_TEMPERATURE_SENSOR", "L3_LIGHT_SENSOR", "L3_ROTATION_SENSOR", "L3_CC_PORT", "L3_STRIP", "L3_NVRAM");
        check(java.util.Arrays.stream(PcbModules.ALL).limit(55).map(m -> m.kind().name()).toList().equals(golden),"old module catalog unchanged");
        // Every existing registered slot preserves its definition and module identity across normalization.
        for (int type=0; type<=55; type++) {
            var tag=PcbTopology.create(3);
            int anchor=34, definition=PcbWiring.component(type,0,0,0,false);
            PcbTopology.set(tag,0,anchor,PcbTopology.COMPONENT);
            PcbTopology.setPart(tag,0,anchor,definition);
            long id=PcbModuleIds.get(tag,anchor);
            var copy=PcbTopology.normalize(tag,3);
            check(copy.getIntArray(PcbWiring.KEY)[anchor]==definition,"preserve slot "+type);
            check(id!=0 && PcbModuleIds.get(copy,anchor)==id,"preserve identity "+type);
            check(PcbWiring.type(definition)==type && PcbWiring.KINDS[type]==PcbModules.ALL[type].kind(),"decode slot "+type);
        }
        int cpuType=java.util.Arrays.asList(PcbWiring.KINDS).indexOf(Kind.L3_CPU);
        var cpu=new PcbCircuitDevice.Part(Kind.L3_CPU,0,1,1e9,2,0,1,false,34,cpuType);
        var label=new PcbCircuitDevice.Part(Kind.L3_EXTERNAL_LABEL,0,1,1e9,2,0,1,false,88,55);
        var bus=new PcbCpuBus(List.of(cpu,label), List.of(new PcbWiring.BusBinding(0,"cpu",0),new PcbWiring.BusBinding(1,"snapshot",1)),34);
        check(bus.contract().getModule("snapshot").registers.get("token").access==ModuleContract.Access.READ,"read-only register");
        check(bus.resolve("snapshot","token",-1,false).kind()==Kind.L3_EXTERNAL_LABEL,"actual scoped reader");
        try { bus.resolve("snapshot","token",-1,true); throw new AssertionError("accepted write"); } catch(IllegalArgumentException expected) {}
        try { bus.resolve("snapshot","value",-1,false); throw new AssertionError("accepted unregistered register"); } catch(IllegalArgumentException expected) {}
        try { bus.resolve("missing","token",-1,false); throw new AssertionError("accepted absent module"); } catch(IllegalArgumentException expected) {}
        Compiler.compile(new Parser(new Lexer("x = snapshot.token\nhalt()\n").tokenize()).parse(),bus.contract());
        try {
            Compiler.compile(new Parser(new Lexer("snapshot.token = 1\nhalt()\n").tokenize()).parse(),bus.contract());
            throw new AssertionError("compiler accepted write");
        } catch(CompilerError expected) {}
        System.out.println("PASS: topology v9 slot round trip, new read-only addressable label register");
    }
}
