package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

public final class OrderChecks {
    static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("order #"+checks);
        checks++;
    }

    public static void main(String[] args) {
        var data=new CompoundTag();
        var record=new CompoundTag();
        record.putString("Dimension","minecraft:overworld");
        record.putLong("Pos",12345L);
        record.putLongArray("Starts",new long[]{1200,7200});
        data.put(FieldMoisture.KEY,record);
        data.putInt("other",7);
        var disk=new CompoundTag();
        disk.putLong("waterTick",987L);
        FieldMoisture.writeHistory(data,disk);
        check(!disk.contains("other") && disk.getLong("waterTick")==987L);
        data.remove(FieldMoisture.KEY);
        FieldMoisture.readHistory(disk,data);
        check(data.getCompound(FieldMoisture.KEY).equals(record) && data.getInt("other")==7);
        disk.getCompound(FieldMoisture.KEY).putLongArray("Starts",new long[]{1200,1201});
        check(data.getCompound(FieldMoisture.KEY).equals(record));
        FieldMoisture.readHistory(disk,data);
        check(!data.contains(FieldMoisture.KEY));
        data.put(FieldMoisture.KEY,record);
        FieldMoisture.readHistory(new CompoundTag(),data);
        check(!data.contains(FieldMoisture.KEY));
        var valve=new BlockPos(-105,70,42);
        var a=valve.east();
        var b=a.south();
        var both=List.of(a,b);
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var sites=new net.minecraft.nbt.ListTag();
        root.put("Sites",sites);
        var site=new CompoundTag();
        sites.add(site);
        for (String key:List.of("Order","Farmer","Town","Owner")) site.putUUID(key,UUID.randomUUID());
        site.putLong("Core",valve.north(6).asLong());
        site.putLong("Work",valve.north(5).above().asLong());
        site.putLong("Outlet",valve.asLong());
        site.putLong("First",a.asLong());
        site.putLong("End",b.asLong());
        site.putInt("Min",10);
        site.putInt("Max",90);
        site.putBoolean("Ready",false);
        var old=Earthworks.load(root);
        check(!old.quarantined() && old.save(new CompoundTag(),null).equals(root));
        site.putLongArray("Beds",new long[]{a.asLong(),valve.north(4).east(4).asLong()});
        check(Earthworks.load(root).quarantined());
        site.remove("End");
        var sparse=Earthworks.load(root);
        check(!sparse.quarantined() && sparse.save(new CompoundTag(),null).equals(root));
        var dry=site.copy();
        dry.putUUID("Order",UUID.randomUUID());
        dry.remove("Outlet");
        dry.putLong("First",b.asLong());
        dry.putLongArray("Beds",new long[]{b.asLong(),b.east().asLong()});
        sites.add(dry);
        check(Earthworks.load(root).quarantined());
        dry.putBoolean("Dry",true);
        var pair=Earthworks.load(root);
        check(!pair.quarantined() && pair.save(new CompoundTag(),null).equals(root));
        var layouts=new CompoundTag();
        layouts.putInt("Schema",1);
        layouts.putBoolean("Quarantined",false);
        var only=new net.minecraft.nbt.ListTag();
        layouts.put("Sites",only);
        for (int code=1;FieldLayout.valid(code);code++) {
            var sheet=FieldLayout.place(code,valve);
            var row=site.copy();
            row.putInt("Layout",code);
            if (sheet.dry()) {
                row.remove("Outlet");
                row.putBoolean("Dry",true);
            }
            row.putLongArray("Beds",sheet.beds().stream().mapToLong(BlockPos::asLong).toArray());
            row.putLong("First",sheet.beds().getFirst().asLong());
            only.add(row);
            var field=Earthworks.load(layouts);
            check(!field.quarantined() && field.save(new CompoundTag(),null).equals(layouts));
            row.putInt("Layout",sheet.dry()?1:5);
            check(Earthworks.load(layouts).quarantined());
            only.clear();
        }
        var orderId=dry.getUUID("Order");
        dry.putUUID("Order",site.getUUID("Order"));
        check(Earthworks.load(root).quarantined());
        dry.putUUID("Order",orderId);
        dry.putLongArray("Beds",new long[]{b.asLong(),a.asLong()});
        check(Earthworks.load(root).quarantined());
        dry.putLongArray("Beds",new long[]{b.asLong()});
        dry.putLong("Work",valve.asLong());
        check(Earthworks.load(root).quarantined());
        sites.remove(1);
        for (var bad:List.of(a,valve,a.above(),valve.north(5))) {
            site.putLongArray("Beds",new long[]{a.asLong(),bad.asLong()});
            var invalid=Earthworks.load(root);
            check(invalid.quarantined() && invalid.save(new CompoundTag(),null).equals(root));
        }
        site.putLongArray("Beds",new long[]{});
        check(Earthworks.load(root).quarantined());
        for (var seed:FieldCrop.values()) {
            check(IrrigationForecast.target(seed,null,true)==seed);
            check(IrrigationForecast.target(seed,null,false)==seed);
            for (var planted:FieldCrop.values()) {
                check(IrrigationForecast.target(seed,planted,true)==planted);
                check(IrrigationForecast.target(seed,planted,false)==(seed==planted?seed:null));
            }
        }
        var actor=UUID.randomUUID();
        var care=UUID.randomUUID();
        var field=UUID.randomUUID();
        var water=UUID.randomUUID();
        var id=UUID.randomUUID();
        var port=UUID.randomUUID();
        var source=new CompoundTag();
        source.putUUID(IrrigationOrder.PORT_KEY,port);
        for (var crop:FieldCrop.values()) for (var side:Direction.Plane.HORIZONTAL) {
            var order=new IrrigationOrder(actor,care,field,water,crop,side,id,port,valve,0,true);
            for (int length=1;length<=16;length++) {
                var extended=new IrrigationOrder(actor,care,field,water,crop,side,id,port,valve,length,true);
                check(extended.equals(IrrigationOrder.read(extended.save(),valve)));
                check(extended.plantedOnly().pipes()==length);
            }
            for (int length:new int[]{-1,0,17}) {
                var bad=order.save();
                bad.putInt("Pipes",length);
                check(IrrigationOrder.read(bad,valve)==null);
            }
            var n=order.save();
            check(order.equals(IrrigationOrder.read(n.copy(),valve)));
            check(IrrigationOrder.read(n,a)==null);
            check(IrrigationOrder.read(new CompoundTag(),valve)==null);
            for (String key:n.getAllKeys()) {
                var tag=n.copy();
                tag.remove(key);
                var parsed=IrrigationOrder.read(tag,valve);
                check(parsed==null || key.equals("BeforeSowing") && parsed.equals(order.plantedOnly()));
                tag.putString(key,"?");
                check(IrrigationOrder.read(tag,valve)==null);
            }
            check(order.matches(actor,care,field,water,side,id,source));
            check(!order.matches(care,care,field,water,side,id,source));
            check(!order.matches(actor,id,field,water,side,id,source));
            check(!order.matches(actor,care,id,water,side,id,source));
            check(!order.matches(actor,care,field,id,side,id,source));
            check(!order.matches(actor,care,field,water,side.getOpposite(),id,source));
            check(!order.matches(actor,care,field,water,side,null,source));
            check(!order.matches(actor,care,field,water,side,port,source));
            check(!order.matches(actor,care,field,water,side,id,new CompoundTag()));
            var replacement=source.copy();
            replacement.putUUID(IrrigationOrder.PORT_KEY,UUID.randomUUID());
            check(!order.matches(actor,care,field,water,side,id,replacement));
            check(order.eligible(both,List.of()).equals(both));
            check(order.eligible(both,List.of(b)).equals(List.of(b)));
            var after=IrrigationOrder.read(order.plantedOnly().save(),valve);
            check(!after.beforeSowing() && after.plantedOnly()==after);
            check(after.eligible(both,List.of()).isEmpty());
            check(after.eligible(both,List.of(a)).equals(List.of(a)));
            check(after.eligible(List.of(a),List.of(b)).isEmpty());
            check(after.eligible(both,both).equals(both));
            check(after.eligible(List.of(),both).isEmpty());
        }
        System.out.println("Irrigation orders MODEL PASS checks="+checks);
    }
}
