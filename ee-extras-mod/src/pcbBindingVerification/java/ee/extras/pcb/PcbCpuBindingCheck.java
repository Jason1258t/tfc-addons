package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.lang.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import java.util.*;
import static ee.extras.devtest.PcbCpuBindingFixture.*;

public final class PcbCpuBindingCheck {
    private static PcbWiring.Compiled compile(String fast,String remote) { return PcbWiring.compileAll(topology(fast,remote,false)); }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    /** Устройство платы по точной скомпилированной схеме и таблице шины; ползунок create в положении 37. */
    private static PcbCircuitDevice board(PcbWiring.Compiled compiled) throws Exception {
        CompoundTag tag=PcbChecks.tag(compiled,4);
        int[] positions=new int[64]; int i=0;
        for(var part:compiled.parts()) { if(part.kind()==Kind.L3_KNOB) positions[i]=37; i++; }
        tag.putIntArray("Positions",positions);
        return PcbChecks.device(tag);
    }
    private static void run(PcbCircuitDevice dev,PcbCpuDevice cpu,String code) throws Exception {
        cpu.setProgram(dev.compileSource(code)); cpu.setPowered(true); cpu.start(); cpu.tick(100); // питание платы — как в tickCpus
    }
    private static void rejects(PcbCircuitDevice dev,String code) throws Exception {
        try { dev.compileSource(code); throw new AssertionError("accepted RO: "+code); }
        catch(CompilerError expected) {}
    }
    public static void main(String[] args) throws Exception {
        var bare=new PcbCircuitDevice(null,BlockPos.ZERO,null,null);
        var cpu=new PcbCpuDevice(85,BlockPos.ZERO,null,bare);
        run(bare,cpu,"pin(\"P0\", 42)\nhalt()\n");
        check(cpu.pinOutput(0)==42&&cpu.halted()&&!cpu.errored(),"loaded VM program executes");
        var drawing = programBoard();
        drawing.putString("ProjectName", "Таймер L3");
        var savedDesign = PcbTopology.normalize(drawing, 2);
        check(PcbTopology.level(savedDesign) == 3 && "Таймер L3".equals(savedDesign.getString("ProjectName")),
                "L3 design keeps its own level and name");
        check(PcbTopology.validate(savedDesign) == null, "valid editor design: " + PcbTopology.validate(savedDesign));
        var editor = PcbWiring.compileAll(savedDesign);
        check(editor.error() == null && editor.parts().stream().anyMatch(p -> p.kind() == Kind.L3_EEPROM),
                "program editor fixture has a physical EEPROM");
        var programDevice = board(editor);
        var invalid = programDevice.checkProgram("x = 1\nmissing.value = 7");
        check(!invalid.ok() && invalid.line() == 2, "server diagnoses the second line");
        check(programDevice.checkProgram(EDITOR_PROGRAM).ok(), "client multiline source");
        var live=PcbWiring.compileAll(topology("rapid","fast",true));
        check(live.error()==null,"live drawing compiles");
        var clock=live.parts().stream().filter(p->p.kind()==Kind.CLOCK).findFirst().orElseThrow();
        check(clock.a()==0&&clock.coilA()==0&&clock.b()==1,"physical clock supply/enable and ground terminate at two real distinct contacts: "+clock);
        check(new PcbCpuBus(live.parts(),live.bus(),CPU).has("rapid")&&!new PcbCpuBus(live.parts(),live.bus(),CPU).has("fast"),"physical-clock drawing retains isolated bus scope");
        var compiled=compile("fast","remote");
        var dev=board(compiled); cpu=new PcbCpuDevice(CPU,BlockPos.ZERO,null,dev);
        var contract=dev.cpuBus(CPU);
        check(contract.has("fast")&&contract.has("slow")&&contract.has("create")&&contract.has("strip")&&!contract.has("remote"),"compiled binding scope");
        run(dev,cpu,"fast.period = 37\nslow.period = 91\nstrip[0] = 317\nstrip[4] = 611\npin(\"P0\", fast.period + slow.period)\npin(\"P1\", create.value)\npin(\"P2\", strip[4])\npin(\"P3\", strip[0])\nhalt()\n");
        check(cpu.halted()&&!cpu.errored(),"named bus VM program");
        check(cpu.pinOutput(0)==128&&cpu.pinOutput(1)==370&&cpu.pinOutput(2)==611&&cpu.pinOutput(3)==317,"real pin values: "+cpu.pinOutput(0)+","+cpu.pinOutput(1)+","+cpu.pinOutput(2)+","+cpu.pinOutput(3));
        CompoundTag actual=new CompoundTag(); dev.write(actual);
        int[] periods=actual.getIntArray("L3TimerPeriod"), left=actual.getIntArray("L3TimerLeft");
        check(periods[FAST]==37&&periods[SLOW]==91&&left[FAST]==37&&left[SLOW]==91&&periods[REMOTE]!=37&&periods[REMOTE]!=91,"two address-specific timer writes");
        check(dev.readCpuBusReg(CPU,"strip",null,0)==317&&dev.readCpuBusReg(CPU,"strip",null,4)==611,"two strip sections");
        // The serialized device is actually read by the unload/reload path. Fresh instance, no binding injection.
        var restored=board(compile("unused","far")); restored.read(actual);
        check(restored.busBindings().equals(compiled.bus()),"cold bindings lost or stale");
        var restoredCpu=new PcbCpuDevice(CPU,BlockPos.ZERO,null,restored);
        run(restored,restoredCpu,"pin(\"P0\", fast.period + slow.period)\npin(\"P1\", strip[4])\nhalt()\n");
        check(!restoredCpu.errored()&&restoredCpu.pinOutput(0)==128&&restoredCpu.pinOutput(1)==611,"cold named program sees saved state");
        var malformed=actual.copy();
        var rows=malformed.getList(PcbBusBindingsNbt.KEY,net.minecraft.nbt.Tag.TAG_COMPOUND);
        rows.getCompound(1).putInt("Part", rows.getCompound(0).getInt("Part"));
        restored.read(malformed);
        check(restored.busBindings().isEmpty()&&!restored.cpuBus(CPU).has("fast"),"duplicate saved binding fails closed, no stale names");
        check(!restored.restoreLegacyBusBindings(topology("fast","remote",false)),"malformed present table not silently replaced");
        var legacy=actual.copy(); legacy.remove(PcbBusBindingsNbt.KEY); restored.read(legacy);
        check(restored.busBindings().isEmpty(),"old save starts without invented bindings");
        check(!restored.restoreLegacyBusBindings(topology("rapid","fast",true)),"mismatching board must not restore old table");
        var stillLegacy=new CompoundTag(); restored.write(stillLegacy);
        check(!stillLegacy.contains(PcbBusBindingsNbt.KEY),"early old save keeps recovery eligibility");
        check(restored.restoreLegacyBusBindings(topology("fast","remote",false))&&restored.busBindings().equals(compiled.bus()),"same authoritative topology recovers legacy names");
        var recovered=new CompoundTag(); restored.write(recovered);
        check(recovered.contains(PcbBusBindingsNbt.KEY),"recovered table persisted");


        rejects(dev,"create.value = 12\nhalt()\n"); rejects(dev,"fast.left = 12\nhalt()\n");
        run(dev,cpu,"strip[5] = 999\nhalt()\n"); check(cpu.errored(),"invalid strip index fails");
        check(dev.readCpuBusReg(CPU,"strip",null,4)==611,"invalid index no effect");
        run(dev,cpu,"fast.period = 0\nhalt()\n"); check(cpu.errored()&&dev.readCpuBusReg(CPU,"fast","period",-1)==37,"invalid timer no effect");
        // Общего массива ram на плате больше нет: память данных — только именованный модуль на шине CPU.
        try { dev.compileSource("ram[2] = 42\nhalt()\n"); throw new AssertionError("accepted implicit shared ram"); }
        catch(CompilerError expected) { check(expected.line==1&&expected.getMessage().contains("Нет модуля ram на шине"),"implicit ram: "+expected.getMessage()); }
        // Модуль другой сети шины отсутствует в контракте этого CPU: программа отклоняется при загрузке (doc:59 §6.1).
        try { dev.compileSource("remote.period = 55\nhalt()\n"); throw new AssertionError("accepted module of another bus network"); }
        catch(CompilerError expected) { check(expected.line==1&&expected.getMessage().contains("Нет модуля remote"),"named error: "+expected.getMessage()); }
        var renamed=board(compile("rapid","fast")); var renamedCpu=new PcbCpuDevice(CPU,BlockPos.ZERO,null,renamed);
        check(renamed.cpuBus(CPU).has("rapid")&&!renamed.cpuBus(CPU).has("fast"),"renamed local, old name remote");
        run(renamed,renamedCpu,"rapid.period = 81\npin(\"P0\", rapid.period)\nhalt()\n"); check(!renamedCpu.errored()&&renamedCpu.pinOutput(0)==81,"renamed binding executes");
        System.out.println("CPU VM, named compileAll network, kind, access, two timers, rename, bounds, no implicit RAM: PASS");
    }
}
