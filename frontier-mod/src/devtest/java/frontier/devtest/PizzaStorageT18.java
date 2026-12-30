package frontier.devtest;

import frontier.FactoriaCoreMenu;
import frontier.LandDevelopment;
import frontier.Territory;
import frontier.YardInspection;
import frontier.YardLand;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.action;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** Disposable II storage fixture. No dependency on Industry in the baseline profile. */
final class PizzaStorageT18 {
    static final BlockPos SITE=TARGET.east(), BATTERY=SITE.north(3);
    static final String FRIDGE="destroy_extras:refrigerator", EE="com.george_vi.electroenergetics.";
    static int since;
    static long start,date;
    static Object clock;
    static boolean lit() { return level.getBlockState(SITE).getValue(BlockStateProperties.LIT); }

    // Only the economic readiness predicate is stubbed. Build the actual extension, inspect it,
    // offer eight gallery slots and consume the one-use permit before attempting owner actions.
    static void yard() throws Exception {
        near(CORE);
        owner.containerMenu=new FactoriaCoreMenu(12,owner.getInventory(),CORE);
        GrowthD4.build();
        var offer=YardLand.class.getDeclaredMethod("offer",ServerPlayer.class,BlockPos.class,
                YardLand.Report.class,YardInspection.Report.class,CompoundTag.class);
        var approve=YardLand.class.getDeclaredMethod("approve",ServerPlayer.class,BlockPos.class,UUID.class,BooleanSupplier.class);
        offer.setAccessible(true);
        approve.setAccessible(true);
        var out=new CompoundTag();
        offer.invoke(null,owner,CORE,YardLand.preview(owner,CORE),YardInspection.inspect(owner,CORE),out);
        require(out.getLongArray("Gallery").length==8,"gallery");
        approve.invoke(null,owner,CORE,out.getUUID("GalleryToken"),(BooleanSupplier)()->true);
        require(LandDevelopment.limit(context())==Territory.SECOND_LIMIT,"not II");
        owner.containerMenu=owner.inventoryMenu;
        near(TARGET);
    }

    static IItemHandler port() {
        var inv=level.getCapability(Capabilities.ItemHandler.BLOCK,SITE,null);
        require(inv!=null && inv.getSlots()==9,"expected 9 unsided slots");
        return inv;
    }

    static CompoundTag food(ItemStack stack) {
        var raw=(CompoundTag)stack.save(level.registryAccess());
        var tag=raw.getCompound("components").getCompound("tfc:food");
        require(tag.contains("creation_date",Tag.TAG_ANY_NUMERIC),"undated "+raw);
        return tag;
    }

    static void shelf() throws Exception {
        require(!BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(FRIDGE)),"baseline must exclude Industry");
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:wood/food_shelf/oak")).orElseThrow();
        level.setBlockAndUpdate(SITE.east(),Blocks.BRICKS.defaultBlockState());
        var state=block.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
            state=state.setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.WEST);
        require(level.setBlockAndUpdate(SITE,state),"shelf");
        UUID id=portion(0);
        require(SupperK6Test.menuActions(owner).stream().noneMatch(s->s.startsWith("/frontier-supper pizza shelve ")),"tier I");
        yard();
        var box=chest(TARGET);
        int slot=ready(id).getInt("Slot");
        long before=food(box.getItem(slot)).getLong("creation_date");
        send(owner,"pizza shelve");
        var be=level.getBlockEntity(SITE);
        var inv=(IItemHandler)be.getClass().getMethod("getInventory").invoke(be);
        var held=inv.getStackInSlot(0);
        require(inv.getSlots()==1 && ready(id).getInt("Slot")==28 && labelled(held,id)
                && box.getItem(slot).isEmpty(),"shelf deposit");
        var climate=(boolean)be.getClass().getMethod("isClimateValid").invoke(be);
        var stored=food(held);
        boolean preserved=stored.getList("traits",Tag.TAG_STRING).stream()
                .anyMatch(t->t.getAsString().startsWith("firmalife:shelved"));
        require(climate==preserved && (climate || stored.getLong("creation_date")==before),"storage climate "+stored);
        sell(0,id,48);
        var served=guests[0].getInventory().items.stream().filter(x->labelled(x,id)).findFirst().orElseThrow();
        require(inv.getStackInSlot(0).isEmpty() && food(served).getLong("creation_date")==before
                && food(served).getList("traits",Tag.TAG_STRING).stream().noneMatch(t->t.getAsString().startsWith("firmalife:shelved")),
                "serving date/trait");
        result="PASS tier=II shelf=empty paid=48 date=kept foreign=blocked climate="+climate;
    }

    // Access EE only in the optional profile. Resolve overloaded methods by their parameter types.
    static Object call(Object target,String name,Object... args) throws Exception {
        var type=target instanceof Class<?> c?c:target.getClass();
        methods: for (var m:type.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount()!=args.length) continue;
            for (int i=0;i<args.length;i++) if (!m.getParameterTypes()[i].isInstance(args[i])) continue methods;
            return m.invoke(target instanceof Class<?>?null:target,args);
        }
        throw new NoSuchMethodException(type.getName()+"."+name);
    }
    static Class<?> ee(String name) throws Exception { return Class.forName(EE+name); }
    static void power(int volts) throws Exception {
        var devices=call(ee("devices.device.DevicesSavedData"),"load",level);
        var type=ee("content.creative_battery.CreativeBatteryDevice");
        var battery=call(devices,"getDevice",BATTERY,type);
        require(battery!=null,"missing EE battery");
        type.getField("voltage").set(battery,volts);
        type.getField("acFrequency").set(battery,0);
        call(devices,"setDirty");
    }

    static void install() throws Exception {
        yard();
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(FRIDGE)).orElseThrow();
        var battery=call(ee("CEEBlocks").getField("CREATIVE_BATTERY").get(null),"get");
        require(level.isEmptyBlock(SITE) && level.isEmptyBlock(BATTERY),"occupied");
        level.setBlockAndUpdate(SITE,block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.SOUTH));
        level.setBlockAndUpdate(BATTERY,((net.minecraft.world.level.block.Block)battery).defaultBlockState());
        for (var p:new BlockPos[]{BATTERY,SITE}) {
            var state=level.getBlockState(p);
            call(state.getBlock(),"ensureNodesExist",level,p,state);
        }
        power(0);
        var grid=call(ee("simulation.infrastructure.InfrastructureSavedData"),"load",level);
        var copper=call(ee("CEEWireTypes").getField("COPPER").get(null),"get");
        var node=ee("foundation.nodes.InWorldNode").getConstructor(int.class,BlockPos.class);
        for (int i=0;i<2;i++) call(grid,"connect",node.newInstance(i,BATTERY),node.newInstance(i,SITE),copper);
        // A rounded TFC creation date may still be in the future. The cabinet correctly
        // ignores such food. Use a dated batch before handing it to the real serving path.
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        start=(long)call(clock,"getTicks");
        date=Math.max(0,start-1000);
        var proof=new CompoundTag();
        proof.putUUID("Process",PROCESS);
        for (int i=0;i<9;i++) {
            var id=portion(i,date);
            send(owner,"pizza chill");
            require(ready(id).getInt("Slot")==40+i && labelled(port().getStackInSlot(i),id),"slot "+i);
            proof.putUUID("Id"+i,id);
        }
        portion(9);
        require(SupperK6Test.menuActions(owner).stream().noneMatch(s->s.startsWith("/frontier-supper pizza chill ")),"full");
        data().put(PROOF,proof);
        chest(TARGET).setChanged();
        require(current()==date && !lit(),"initial food or power");
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
        since=-3;
    }

    static void readings(String phase) throws Exception {
        var grid=call(ee("simulation.infrastructure.InfrastructureSavedData"),"load",level);
        var node=ee("foundation.nodes.InWorldNode").getConstructor(int.class,BlockPos.class);
        for (int i=0;i<2;i++)
            require((boolean)call(grid,"isConnected",node.newInstance(i,BATTERY),node.newInstance(i,SITE)),"wire "+i);
        var battery=ee("content.creative_battery.CreativeBatteryDevice");
        var source=call(call(ee("devices.device.DevicesSavedData"),"load",level),"getDevice",BATTERY,battery);
        var device=call(level.getBlockEntity(SITE),"device");
        require(source!=null && device!=null,"missing EE device "+source+" / "+device);
        System.out.println(LOG+"fridge "+phase+" tick="+ticks+" set="+battery.getField("voltage").get(source)
                +" V="+call(device,"measuredVoltage")+" A="+call(device,"measuredCurrent")
                +" lit="+lit()+" date="+current()+" now="+call(clock,"getTicks"));
        if (lit()) require((boolean)call(device,"hasWorkingPower"),"lit without power");
    }

    static long current() { return food(port().getStackInSlot(0)).getLong("creation_date"); }
    static void monitor() throws Exception {
        require(ticks<600,"power timeout "+since);
        long now=(long)call(clock,"getTicks");
        // As in Industry ColdTest, let EE register both devices at zero load voltage first.
        if (since==-3) {
            require(!lit() && current()==date,"cooled before power");
            if (now-start<20) return;
            readings("baseline");
            power(120);
            since=0;
        } else if (since==0) {
            if (!lit()) {
                if (ticks==220 || ticks==599) readings("waiting");
                return;
            }
            readings("on");
            since=ticks;
            start=now;
            date=current();
        } else if (since>0) {
            require(lit(),"power interrupted");
            if (now-start<40) return;
            require(current()-date==now-start-(now/4-start/4),"quarter age "+start+" "+now+" "+date+" "+current());
            readings("quarter");
            power(0);
            since=-1;
        } else if (!lit()) {
            if (since==-1) {
                since=-2;
                start=now;
                date=current();
            } else if (now-start>=40) {
                require(current()==date && count(SPUR)==0,"unpowered age");
                readings("off");
                data().getCompound(PROOF).putLong("Date",date);
                chest(TARGET).setChanged();
                result="SAVED tier=II slots=9 full=true cold=1/4 off=1 paid=0";
            }
        }
    }

    static void thaw() throws Exception {
        var proof=data().getCompound(PROOF);
        require(!PROCESS.equals(proof.getUUID("Process")) && !lit() && current()==proof.getLong("Date"),"reload");
        for (int i=0;i<9;i++) require(labelled(port().getStackInSlot(i),proof.getUUID("Id"+i)),"reload slot "+i);
        sell(8,proof.getUUID("Id8"),48);
        require(port().getStackInSlot(8).isEmpty(),"last slot");
        var cmd=action(guests[0],"pizza collect");
        Class.forName("net.dries007.tfc.common.component.food.FoodCapability").getMethod("setRotten",ItemStack.class)
                .invoke(null,port().getStackInSlot(0));
        level.getBlockEntity(SITE).setChanged();
        require(click(guests[0],cmd)==0 && count(SPUR)==48,"rotten paid");
        send(owner,"pizza discard");
        require(ready(proof.getUUID("Id0")).isEmpty() && count(SPUR)==48
                && guests[0].getInventory().countItem(item(SPUR).getItem())==48,"discard");
        for (int i=0;i<8;i++) require(labelled(port().getStackInSlot(i),proof.getUUID("Id"+i)),"lost slot "+i);
        result="PASS slots=9 reload=true sold=1 slot=8 paid=48 foreign=blocked rotten=retained discard=free";
    }

    static void step() throws Exception {
        switch (mode) {
            case "shelf" -> shelf();
            case "cold" -> { if (ticks==155) install(); else monitor(); }
            case "thaw" -> thaw();
            default -> throw new AssertionError(mode);
        }
    }
}
