package tfcstudio.goingnuclearextras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import ee.extras.api.ExternalGameLabels;
import ee.extras.pcb.PcbCircuitBlock;
import ee.extras.pcb.PcbCircuitDevice;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import java.lang.reflect.Method;
import java.util.*;
import static tfcstudio.goingnuclearextras.devtest.GoingLabelDevtest.*;

/** Test-only neutral game labels: one apple/carrot chest, observed through a real L3 board on natural ticks.
 * No private Going access, no controller, no direct CPU tick or injected device state. Reflection only
 * reuses EE package-private topology/check facade as the existing production-repo devtest does. */
public final class PcbWorldLabelProbe {
    private static final BlockPos BOARD=new BlockPos(100,-60,100), SUPPLY=BOARD.east(4), FIRST=BOARD.south(), SECOND=BOARD.west();
    private static final int CPU=34, LABEL=40, ROM=135, CLOCK=108;
    private static final int A=101,B=202;
    private static final String PROGRAM="iteration = 0\nwhile True:\n    observed = snapshot.token\n    iteration += 1\n    pin(\"P0\", observed + 1)\n    wait(2)\n";
    private static int previousIteration;
    private PcbWorldLabelProbe(){}
    public static void registerProvider(){
        check(ExternalGameLabels.register(1,"going_nuclear_extras_devtest:neutral_labels","minecraft:chest",Map.of("going_nuclear_extras_devtest:apple",A,"going_nuclear_extras_devtest:carrot",B),source->{
            if (!(source instanceof ChestBlockEntity chest))return null;
            if(chest.getItem(0).is(Items.APPLE))return "going_nuclear_extras_devtest:apple";
            if(chest.getItem(0).is(Items.CARROT))return "going_nuclear_extras_devtest:carrot";
            return null;
        }),"neutral provider registered in devtest only");
    }
    private static Class<?> internal(String s){try{return Class.forName("ee.extras.pcb."+s);}catch(ClassNotFoundException ex){throw new IllegalStateException(ex);}}
    private static Object invoke(Class<?> owner,Object receiver,String name,Class<?>[] sig,Object... args){
        try{Method m=owner.getDeclaredMethod(name,sig);m.setAccessible(true);return m.invoke(receiver,args);}catch(ReflectiveOperationException ex){throw new IllegalStateException(name,ex);}
    }
    private static Object get(Class<?> owner,String field){try{var f=owner.getDeclaredField(field);f.setAccessible(true);return f.get(null);}catch(ReflectiveOperationException ex){throw new IllegalStateException(field,ex);}}
    private static int[] neighbors(int p){return new int[]{p%16>0?p-1:-1,p%16<15?p+1:-1,p>=16?p-16:-1,p<240?p+16:-1};}
    private record Spec(int anchor,PcbCircuitDevice.Kind kind,String name) {}
    private static CompoundTag topology(){
        // Same positioned-contact clock routing as existing PcbCpuBindingFixture, with a reader and paid EEPROM.
        Class<?> wiring=internal("PcbWiring"), modules=internal("PcbModules"), names=internal("PcbModuleBusNames");
        var kinds=(PcbCircuitDevice.Kind[])get(wiring,"KINDS");
        var specs=List.of(new Spec(CPU,PcbCircuitDevice.Kind.L3_CPU,"cpu"),new Spec(LABEL,PcbCircuitDevice.Kind.L3_EXTERNAL_LABEL,"snapshot"),new Spec(ROM,PcbCircuitDevice.Kind.L3_EEPROM,"rom"),new Spec(CLOCK,PcbCircuitDevice.Kind.CLOCK,""));
        var tag=PcbTopology.create(3); Set<Integer> blocked=new HashSet<>(); Map<Spec,Integer> pins=new LinkedHashMap<>();
        for(var s:specs){
            int type=Arrays.asList(kinds).indexOf(s.kind());check(type>=0,"physical module catalog");
            int def=(Integer)invoke(wiring,null,"component",new Class[]{int.class,int.class,int.class,int.class,boolean.class},type,0,5,3,false);
            Object module=invoke(modules,null,"get",new Class[]{int.class},def);Class<?> mc=module.getClass();
            int width=(Integer)invoke(mc,module,"width",new Class[]{}),height=(Integer)invoke(mc,module,"height",new Class[]{}),bus=(Integer)invoke(mc,module,"busPin",new Class[]{}),count=(Integer)invoke(mc,module,"pins",new Class[]{});
            for(int y=0;y<height;y++)for(int x=0;x<width;x++)check(blocked.add(s.anchor()+16*y+x),"physical module overlap");
            PcbTopology.set(tag,0,s.anchor(),PcbTopology.COMPONENT);
            invoke(PcbTopology.class,null,"setPart",new Class[]{CompoundTag.class,int.class,int.class,int.class},tag,0,s.anchor(),def);
            if(bus>=0)invoke(names,null,"put",new Class[]{CompoundTag.class,int.class,String.class},tag,s.anchor(),s.name());
            for(int i=0;i<count;i++){
                int p=(Integer)invoke(wiring,null,"pinCell",new Class[]{int.class,int.class,int.class},s.anchor(),def,i);check(p>=0,"physical pin on board");
                if(i==bus)pins.put(s,p);else{blocked.add(p);PcbTopology.set(tag,0,p,PcbTopology.TRACE);}
            }
        }
        int start=pins.get(specs.getFirst());
        for(int end:pins.values()){
            int[] prev=new int[256];Arrays.fill(prev,-2);prev[start]=-1;var q=new ArrayDeque<Integer>();q.add(start);
            while(!q.isEmpty()&&prev[end]==-2){int p=q.remove();for(int n:neighbors(p))if(n>=0&&!blocked.contains(n)&&prev[n]==-2){prev[n]=p;q.add(n);}}
            check(prev[end]!=-2,"wire physical reader and EEPROM to CPU");for(int p=end;p!=-1;p=prev[p])PcbTopology.set(tag,0,p,PcbTopology.BUS);
        }
        for(int p:new int[]{107,92,94}){PcbTopology.set(tag,0,p,PcbTopology.VIA);PcbTopology.set(tag,1,p,PcbTopology.VIA);}
        for(int p:new int[]{91,93})PcbTopology.set(tag,1,p,PcbTopology.TRACE);
        PcbTopology.set(tag,0,95,PcbTopology.TERMINAL);
        for(int p:new int[]{140,142}){PcbTopology.set(tag,0,p,PcbTopology.VIA);PcbTopology.set(tag,2,p,PcbTopology.VIA);}
        PcbTopology.set(tag,2,141,PcbTopology.TRACE);PcbTopology.set(tag,0,143,PcbTopology.TERMINAL);
        invoke(internal("PcbFootprint"),null,"rebuildPinCuts",new Class[]{CompoundTag.class},tag);
        Object result=invoke(wiring,null,"compileAll",new Class[]{CompoundTag.class},tag);
        check(invoke(result.getClass(),result,"error",new Class[]{})==null,"real physical topology compile");return tag;
    }
    private static PcbCircuitDevice device(ServerLevel l){var d=DevicesSavedData.load(l).getDevice(BOARD,PcbCircuitDevice.class);check(d!=null,"real board device");return d;}
    private static void placeChest(ServerLevel l,BlockPos p,boolean apple){l.setBlockAndUpdate(p,Blocks.CHEST.defaultBlockState());check(l.getBlockEntity(p) instanceof ChestBlockEntity,"neutral chest actual entity");((ChestBlockEntity)l.getBlockEntity(p)).setItem(0,new ItemStack(apple?Items.APPLE:Items.CARROT));}
    private static void placeDesk(ServerLevel l,BlockPos p){var id=ResourceLocation.parse("goingnuclear:control_desk");check(BuiltInRegistries.BLOCK.containsKey(id),"actual desk block registered");l.setBlockAndUpdate(p,BuiltInRegistries.BLOCK.get(id).defaultBlockState());check(l.getBlockEntity(p) instanceof com.example.goingnuclear.desk.ControlDeskBlockEntity,"actual unlinked desk entity");}
    private static void wire(ServerLevel l,BlockPos a,int na,BlockPos b,int nb){for(var p:new BlockPos[]{a,b}){var st=l.getBlockState(p);if(st.getBlock() instanceof ElectricalDeviceBlock<?> eb)eb.ensureNodesExist(l,p,st);}InfrastructureSavedData.load(l).connect(new InWorldNode(na,a),new InWorldNode(nb,b),CEEWireTypes.COPPER.get());}
    private static int build(CommandSourceStack s){
        var l=s.getLevel();for(var p:new BlockPos[]{BOARD,SUPPLY,FIRST,SECOND,BOARD.east(),BOARD.north()})check(l.isLoaded(p),"fixture positions already loaded");
        var tag=topology(); // fail before world placement if geometry is invalid
        for(var p:new BlockPos[]{BOARD,SUPPLY,FIRST,SECOND,BOARD.east(),BOARD.north()})l.setBlockAndUpdate(p,Blocks.AIR.defaultBlockState());
        l.setBlockAndUpdate(BOARD,PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM,true));
        // Default UP-facing board activates its VM from mounted NORTH redstone, not from either label source.
        l.setBlockAndUpdate(BOARD.north(),Blocks.REDSTONE_BLOCK.defaultBlockState());
        l.setBlockAndUpdate(SUPPLY,CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        placeChest(l,FIRST,true);
        var stack=PcbItems.L3_BOARD.toStack();PcbTopology.attach(stack,tag);stack.set(PcbItems.EEPROM_SOURCE.get(),PROGRAM);
        ((PcbCircuitBlock)l.getBlockState(BOARD).getBlock()).setPlacedBy(l,BOARD,l.getBlockState(BOARD),FakePlayerFactory.getMinecraft(l),stack);
        var d=device(l);CompoundTag circuit=new CompoundTag();d.write(circuit);
        var parts=circuit.getList("Circuit",Tag.TAG_COMPOUND);check(parts.stream().anyMatch(t->((CompoundTag)t).getString("Kind").equals("L3_EXTERNAL_LABEL")&&((CompoundTag)t).getInt("ModuleType")==55),"actual placed slot55");
        check(parts.stream().anyMatch(t->((CompoundTag)t).getString("Kind").equals("L3_EEPROM")),"paid physical EEPROM");
        check(circuit.getInt("Terminals")==2,"actual two exposed board contacts");
        var clock=parts.stream().map(t->(CompoundTag)t).filter(t->t.getString("Kind").equals("CLOCK")).findFirst().orElseThrow(()->new IllegalStateException("GOING1080_ASSERTFAIL physical clock absent"));
        check(clock.getInt("A")==0&&clock.getInt("CoilA")==0&&clock.getInt("B")==1,"actual clock supply and enable share terminal 0, return terminal 1");
        checkEnable(l);
        wire(l,SUPPLY,1,BOARD,0);wire(l,SUPPLY,0,BOARD,1);
        var battery=DevicesSavedData.load(l).getDevice(SUPPLY,CreativeBatteryDevice.class);check(battery!=null,"actual game test supply");
        battery.voltage=5;battery.acFrequency=0;
        ((SmartBlockEntity)l.getBlockEntity(SUPPLY)).getBehaviour(ScrollValueBehaviour.TYPE).setValue(5000);
        // Read-only compile request only, no write/injection to a source or CPU state.
        Object result=invoke(PcbCircuitDevice.class,d,"checkProgram",new Class[]{String.class},"snapshot.token = 7\nhalt()\n");
        check(!(Boolean)invoke(result.getClass(),result,"ok",new Class[]{}),"actual board rejects source register write");
        check(d.readBusRegByName("snapshot","token",-1)==-1,"legacy name path cannot read new token");
        previousIteration=0;return ok(s,"l3 placed slot55+EEPROM program natural ticks ready");
    }
    private static int checkEnable(ServerLevel l){
        Direction input=(Direction)invoke(PcbCircuitBlock.class,null,"mountedDirection",new Class[]{Direction.class,Direction.class},Direction.NORTH,l.getBlockState(BOARD).getValue(PcbCircuitBlock.FACING));
        check(input==Direction.NORTH&&!BOARD.relative(input).equals(FIRST)&&!BOARD.relative(input).equals(SECOND),"board enable separate from label sources");
        int signal=l.getSignal(BOARD.relative(input),input);
        check(l.getBlockState(BOARD.relative(input)).is(Blocks.REDSTONE_BLOCK)&&signal>0,"actual board enable redstone signal="+signal);
        return signal;
    }
    private static int expect(CommandSourceStack s,int wanted){
        var l=s.getLevel();var d=device(l);var board=l.getBlockEntity(BOARD);check(board!=null,"actual board entity");
        int signal=checkEnable(l);
        var all=board.getUpdateTag(l.registryAccess());
        var tag=all.getCompound("Cpu"+CPU);var vars=tag.getCompound("variables");
        int iteration=vars.getInt("iteration"),observed=vars.getInt("observed");int[] outputs=tag.getIntArray("Outputs");
        var saved=new CompoundTag();d.write(saved);
        var cpu=(ee.extras.pcb.PcbProgramPackets.CpuStatus)invoke(PcbCircuitDevice.class,d,"cpuStatus",new Class[]{int.class},0);
        // Diagnostic does not execute the VM, inject a token or substitute a direct provider read for its output.
        String diagnostic="enable="+signal+" cpuTag="+all.contains("Cpu"+CPU)+" loaded="+tag.getBoolean("EepromLoaded")+" running="+tag.getBoolean("Running")+" halted="+cpu.halted()+" errored="+cpu.errored()+" budget="+cpu.budget()+" pc="+cpu.pc()+" iteration="+iteration+" previous="+previousIteration+" observed="+observed+" wanted="+wanted+" outputs="+Arrays.toString(outputs)+" burnt="+saved.getBoolean("Burnt")+" loadError="+cpu.loadError()+" error="+cpu.error();
        check(all.contains("Cpu"+CPU)&&tag.getBoolean("EepromLoaded")&&tag.getBoolean("Running")&&!cpu.halted()&&!cpu.errored()&&vars.contains("observed")&&iteration>previousIteration,"naturally advancing actual CPU: "+diagnostic);
        check(observed==wanted&&outputs.length==4&&outputs[0]==wanted+1,"actual CPU output encoding: "+diagnostic);
        check(!saved.getBoolean("Burnt"),"board remains intact: "+diagnostic);previousIteration=iteration;
        return ok(s,"l3 cpu_token="+observed+" iteration="+iteration+" pin0="+outputs[0]);
    }
    public static int command(CommandSourceStack s,String action){
        var l=s.getLevel();return switch(action){
            case "build"->build(s);
            case "a"->{placeChest(l,FIRST,true);yield ok(s,"neutral A");}
            case "b"->{placeChest(l,FIRST,false);yield ok(s,"neutral B");}
            case "duplicate"->{placeChest(l,SECOND,true);yield ok(s,"two loaded neutral sources");}
            case "remove"->{l.setBlockAndUpdate(FIRST,Blocks.AIR.defaultBlockState());l.setBlockAndUpdate(SECOND,Blocks.AIR.defaultBlockState());yield ok(s,"sources absent");}
            case "restore"->{l.setBlockAndUpdate(SECOND,Blocks.AIR.defaultBlockState());placeChest(l,FIRST,true);yield ok(s,"one neutral source restored");}
            case "desk-ambiguous"->{placeChest(l,FIRST,true);placeDesk(l,SECOND);yield ok(s,"neutral plus actual unlinked desk (registration discrimination)");}
            case "desk-only"->{l.setBlockAndUpdate(FIRST,Blocks.AIR.defaultBlockState());placeDesk(l,SECOND);yield ok(s,"actual unlinked desk only");}
            case "unloaded-guard"->{var p=new BlockPos(10000,-60,10000);check(!l.isLoaded(p),"distant reader already unloaded");check(ExternalGameLabels.readAdjacent(l,p)==-1&&!l.isLoaded(p),"unloaded reader stays unloaded");yield ok(s,"unloaded_reader_no_load=1 (not powered-board neighbour case)");}
            case "expect-a"->expect(s,A);case "expect-b"->expect(s,B);case "expect-unavailable"->expect(s,-1);
            default->throw new IllegalArgumentException(action);
        };}
}
