package frontier;

import frontier.client.CheesePage;
import io.netty.buffer.Unpooled;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.RegistryFriendlyByteBuf;

/** No game process. Historical data is read from the stand cache, never written back. */
public final class BookChecks {
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
    }
    private static CompoundTag read(Path root,String job,String file) throws Exception {
        return NbtIo.readCompressed(root.resolve(job+"/world/data/frontier_"+file+".dat"),
                NbtAccounter.unlimitedHeap()).getCompound("data");
    }
    private static void oldWorld(Path root) throws Exception {
        var old=read(root,"20261228-153124-dbf0","territory");
        check("minecraft:overworld".equals(old.getString("Dimension")),"dimension");
        var copy=old.copy();
        copy.putString("Dimension","offline");
        var map=Territory.load(null,copy);
        check(!map.quarantined() && map.history().isEmpty(),"old registry");
        var field=map.parcel(UUID.fromString("4093490a-8abc-4069-8c57-734c55c2fa65"));
        check(field.cells().size()==36 && field.kind()==Territory.Kind.FIELD
                && field.state()==Territory.State.ACTIVE,"old field");
        var before=map.save(new CompoundTag(),null);
        for (var p:field.cells()) {
            check(map.at(p)==field && map.inside(field.town(),p),"lost cell "+p);
            try {
                map.chest(field.town(),field.owner(),p,true);
                throw new AssertionError("permitted storage "+p);
            } catch (IllegalArgumentException expected) { }
        }
        check(before.equals(map.save(new CompoundTag(),null)) && !map.isDirty(),"mutated after refusal");
        var survey=LandSurvey.load(read(root,"20261228-152104-c53b","land_survey"));
        var site=survey.at(new BlockPos(1628,200,1613));
        check(site!=null && site.id().equals(UUID.fromString("a6785c6a-c44d-416b-bd75-7e21b2084962"))
                && site.version()==2 && site.reviewed() && site.use()==LandSurvey.Use.MILL,"old annotation");
        System.out.println("PASS wave8 saved field 36/36 protected, no new orders, manual MILL v2 intact");
    }
    private static void oldSurvey(Path root) throws Exception {
        var image=read(root,"20261228-184152-c98e","territory");
        check("minecraft:overworld".equals(image.getString("Dimension")) && image.getInt("ExpeditionFormat")==1,
                "expected old stand survey");
        var copy=image.copy();
        copy.putString("Dimension","offline");
        var map=Territory.load(null,copy);
        var id=new UUID(9,2);
        for (int i=0;i<3;i++) {
            check(!map.quarantined() && map.history().size()==2 && map.outstanding().size()==1,"expedition count");
            var old=map.survey(id);
            check(old.worker.equals(UUID.fromString("2d04345b-7c17-4160-b6b0-571414e4d25f"))
                    && old.perCorner() && old.phase==SurveyOrder.Phase.BLOCKED && !old.kit
                    && old.held()==4 && old.visited==0 && map.area(old.town)==512
                    && map.earnings(old.town,old.worker)==0 && map.survey(new UUID(9,1)).held()==0,
                    "changed old reservation");
            var next=map.save(new CompoundTag(),null);
            check(next.getInt("ExpeditionFormat")==2,"migration version");
            map=Territory.load(null,next);
        }
        System.out.println("PASS archived T2 v1 -> v2 reload x3, original NPC, 512 blocks, 4 held, no new income");
    }
    private static HashSet<LandBook.Moisture> reachable() {
        var seen=new HashSet<LandBook.Moisture>();
        var next=new ArrayDeque<LandBook.Moisture>();
        next.add(new LandBook.Moisture(0,100));
        while (!next.isEmpty()) {
            var range=next.remove();
            if (!seen.add(range)) continue;
            for (int by:LandBook.Moisture.STEPS) {
                var min=range.move(true,by);
                var max=range.move(false,by);
                check(min.high()==range.high() && max.low()==range.low()
                        && min.low()==Math.min(range.high(),Math.max(0,range.low()+by))
                        && max.high()==Math.max(range.low(),Math.min(100,range.high()+by)),"moisture buttons");
                next.add(min);
                next.add(max);
            }
        }
        return seen;
    }
    private static void pens() {
        var a=new BlockPos(-32,115,21);
        var b=a.offset(-15,0,-15);
        var work=a.east(3);
        var barrel=a.south(2);
        UUID worker=new UUID(18,501), other=new UUID(18,502), id=new UUID(18,503);
        for (int dx=-16;dx<=16;dx++) for (int dz=-16;dz<=16;dz++) for (int dy=-1;dy<=1;dy++) {
            var end=a.offset(dx,dy,dz);
            boolean valid=dy==0 && Math.max(Math.abs(dx),Math.abs(dz))<16;
            check((LandBook.penQuote(14,a,end,worker,barrel)!=null)==valid,"inclusive hoof plane "+end);
        }
        check(LandBook.penQuote(14,a,b,LandBook.NONE,barrel)==null,"no worker");
        var quote=LandBook.penQuote(14,a,b,worker,barrel);
        check(new LandBook.Request(14,LandBook.Action.PEN_QUOTE,barrel,a,b,worker,0,0).equals(quote),"preserve A/B");
        var pen=new DairyPens.Pen(id,new UUID(18,504),new UUID(18,505),a.west(),new UUID(18,506),worker,work,barrel,a,b,DairyTfc.Milk.COW);
        check(pen.contains(a) && pen.contains(b) && !pen.contains(a.above()) && !pen.contains(b.west()),"pen plane");
        var card=pen.describe();
        card.remove("Pen");
        card.putBoolean("Success",true);
        card.putString("Action","PEN_QUOTE");
        card.putInt("Cows",0);
        card.putInt("Ready",0);
        card.putString("Estimate","empty pen");
        card.putLong("Signature",-404);
        var signed=LandBook.penApproval(quote,card);
        check(new LandBook.Request(14,LandBook.Action.PEN_ASSIGN,barrel,a,b,worker,-404,0).equals(signed),"empty pen");
        for (var key:card.getAllKeys()) {
            var broken=card.copy();
            broken.remove(key);
            if (key.equals("Species") || key.equals("Capacity")) check(signed.equals(LandBook.penApproval(quote,broken)),"legacy cow quote");
            else check(LandBook.penApproval(quote,broken)==null,"missing pen "+key);
        }
        var vat=card.copy();
        vat.putInt("Capacity",60000);
        check(LandBook.penApproval(quote,vat)==null,"no tap for large vat");
        vat.putUUID("Tap",new UUID(18,999));
        vat.putLong("Low",barrel.north().asLong());
        check(signed.equals(LandBook.penApproval(quote,vat)),"valid vat");
        vat.putLong("Low",barrel.below().asLong());
        check(LandBook.penApproval(quote,vat)==null,"tap above floor");
        for (var wrong:new LandBook.Request[]{LandBook.penQuote(14,b,a,worker,barrel),LandBook.penQuote(14,a,b,other,barrel),
                LandBook.penQuote(14,a,b,worker,work),signed})
            check(LandBook.penApproval(wrong,card)==null,"stale pen selection");
        card.putInt("Ready",1);
        check(LandBook.penApproval(quote,card)==null,"invalid ready count");
        card.putInt("Cows",2);
        card.putUUID("Pen",id);
        check(LandBook.penApproval(quote,card)==null,"ambiguous pen quote");
        card.putString("Action","PEN_ASSIGN");
        check(!LandBook.penResult(quote,card,true),"signature reused as pen receipt");
        card.remove("Signature");
        check(LandBook.penResult(quote,card,true) && LandBook.penStop(14,card)==null,"new herd count and no stop token");
        var row=pen.describe();
        row.putInt("Ready",0);
        row.putInt("Cows",1);
        row.putLong("StopSignature",405);
        var stop=LandBook.penStop(14,row);
        check(new LandBook.Request(14,LandBook.Action.PEN_STOP,barrel,a,b,worker,405,0).equals(stop),"stop one pen");
        card.putString("Action","PEN_STOP");
        check(LandBook.penStopped(stop,row,card),"accept stop even if herd changed");
        row.putLong("StopSignature",406);
        check(!LandBook.penStopped(stop,row,card),"stop token rotated");
        row.putLong("StopSignature",405);
        card.putUUID("Pen",other);
        check(!LandBook.penStopped(stop,row,card),"replacement pen must not match");
        var list=new net.minecraft.nbt.ListTag();
        var own=new CompoundTag();
        own.putUUID("Worker",worker);
        var foreign=new CompoundTag();
        foreign.putUUID("Worker",other);
        list.add(foreign);list.add(new CompoundTag());list.add(own);
        var roster=new CompoundTag();
        roster.put("Animals",list);
        check(LandBook.dairyAnimals(roster,worker).size()==1 && LandBook.dairyAnimals(roster,worker).getCompound(0).equals(own)
                && LandBook.dairyAnimals(roster,other).size()==1 && LandBook.dairyAnimals(roster,other).getCompound(0).equals(foreign)
                && LandBook.dairyAnimals(roster,LandBook.NONE).isEmpty() && list.size()==3,"manual milking by worker");
        System.out.println("PASS pen A/B, empty herd approval, stop by pen and worker-specific cows");
    }
    private static void milkTypes() {
        var a=new BlockPos(18,45,-22);
        var b=a.offset(5,0,4);
        var worker=new UUID(18,651);
        var pens=new net.minecraft.nbt.ListTag();
        var barrels=new net.minecraft.nbt.ListTag();
        var list=new CompoundTag();
        list.put("Pens",pens);
        list.put("Barrels",barrels);
        for (int type=0;type<3;type++) {
            var receiver=b.east(type+1);
            var card=new CompoundTag();
            card.putString("Action","PEN_QUOTE");
            card.putBoolean("Success",true);
            card.putLong("First",a.asLong());
            card.putLong("Last",b.asLong());
            card.putLong("Receiver",receiver.asLong());
            card.putLong("Work",a.west().asLong());
            card.putUUID("Worker",worker);
            card.putInt("Cows",1);
            card.putInt("Ready",1);
            card.putString("Estimate","milk");
            card.putLong("Signature",211+type);
            // Omit Species only for the legacy cow format.
            if (type!=0) card.putInt("Species",type);
            var quote=LandBook.penQuote(14,a,b,worker,receiver,type);
            var wrong=LandBook.penQuote(14,a,b,worker,receiver,(type+1)%3);
            var approval=LandBook.penApproval(quote,card);
            check(approval!=null && approval.choice()==type && approval.revision()==211+type
                    && LandBook.penApproval(wrong,card)==null,"quote species "+type);
            card.remove("Signature");
            card.putUUID("Pen",new UUID(18,660+type));
            card.putString("Action","PEN_ASSIGN");
            check(LandBook.penResult(quote,card,true) && !LandBook.penResult(wrong,card,true),"receipt type");
            card.putString("Action","PEN_STOP");
            var row=card.copy();
            row.putLong("StopSignature",221+type);
            var stop=LandBook.penStop(14,row);
            check(stop!=null && stop.choice()==type && LandBook.penStopped(stop,row,card),"stop species "+type);
            card.putInt("Species",(type+1)%3);
            check(!LandBook.penStopped(stop,row,card),"stop cannot change species");
            pens.add(row);
            var barrel=new CompoundTag();
            barrel.putLong("Pos",receiver.asLong());
            barrel.putInt("Milk",1000);
            if (type!=0) barrel.putInt("Species",type);
            barrels.add(barrel);
            var spare=barrel.copy();
            spare.putLong("Pos",receiver.south().asLong());
            barrels.add(spare);
        }
        var empty=new CompoundTag();
        empty.putLong("Pos",a.north().asLong());
        empty.putInt("Milk",0);
        empty.putInt("Species",-1);
        barrels.add(empty);
        for (int type=0;type<3;type++) {
            var own=LandBook.dairyBarrels(list,worker,type);
            var spare=LandBook.dairyBarrels(list,LandBook.NONE,type);
            check(own.size()==1 && own.getCompound(0).equals(barrels.getCompound(2*type))
                    && spare.size()==2 && spare.contains(empty) && spare.contains(barrels.getCompound(2*type+1))
                    && LandBook.dairyBarrels(list,new UUID(18,652),type).isEmpty(),"owned and free barrels "+type);
        }
        barrels.getCompound(2).putInt("Species",2);
        check(LandBook.dairyBarrels(list,worker,1).isEmpty(),"wrong fluid in goat barrel");
        barrels.getCompound(2).putInt("Species",-1);
        barrels.getCompound(2).putInt("Milk",0);
        check(LandBook.dairyBarrels(list,worker,1).size()==1,"empty assigned barrel");
        for (int invalid:new int[]{-1,3,Integer.MAX_VALUE}) {
            var broken=pens.getCompound(0).copy();
            broken.putInt("Species",invalid);
            check(LandBook.penQuote(14,a,b,worker,a.east(),invalid)==null && LandBook.penStop(14,broken)==null
                    && LandBook.dairyBarrels(list,worker,invalid).isEmpty(),"unknown type "+invalid);
        }
        var vessel=new CompoundTag();
        for (int cap:new int[]{4000,10000,60000,180000,225000}) {
            if (cap!=4000) vessel.putInt("Capacity",cap);
            for (int n:new int[]{-1000,0,500,3000,4000,cap-1000,cap-1,cap,Integer.MAX_VALUE}) {
                vessel.putInt("Milk",n);
                check(LandBook.milkCapacity(vessel)==cap && LandBook.milkRoom(vessel)==(n>=0 && n%1000==0 && n<cap),
                        "full portions only "+n+"/"+cap);
            }
        }
        vessel.putInt("Milk",1000);
        for (int bad:new int[]{0,3999,5000,224000,Integer.MAX_VALUE}) {
            vessel.putInt("Capacity",bad);
            check(!LandBook.milkRoom(vessel),"invalid vat capacity "+bad);
        }
        System.out.println("PASS milk types 3, barrel and 4 tank sizes, legacy cow, unique barrel per species, independent signature and stop");
    }
    private static void dairy() {
        var core=new BlockPos(46,62,-88);
        var work=core.east(4);
        var receiver=core.west(7);
        UUID worker=new UUID(18,77),cow=new UUID(18,78),vacancy=new UUID(18,79),town=new UUID(18,80);
        var preview=LandBook.dairyQuote(33,core,work,cow,receiver);
        var card=new CompoundTag();
        card.putBoolean("Success",true);
        card.putString("Action","DAIRY_QUOTE");
        card.putUUID("Worker",worker);
        card.putUUID("Animal",cow);
        card.putLong("Work",work.asLong());
        card.putLong("Receiver",receiver.asLong());
        card.putInt("Milk",2000);
        card.putInt("Portion",1000);
        card.putString("Estimate","Одна дойка");
        card.putLong("Signature",-72);
        var signed=LandBook.dairyApproval(preview,card);
        check(new LandBook.Request(33,LandBook.Action.DAIRY_ASSIGN,core,work,receiver,cow,-72,0).equals(signed),"dairy signature");
        for (String key:card.getAllKeys()) {
            var broken=card.copy();
            broken.remove(key);
            check(LandBook.dairyApproval(preview,broken)==null,"missing "+key);
        }
        var terms=new DairyBook.Terms(null,town,vacancy,worker,work,cow,receiver,1,2000,"A","B","C");
        var offer=new DairyBook.Offer(-72,1100,terms,null,null,null,null,null);
        for (var animal:java.util.List.of(cow,worker))
            for (var w:java.util.List.of(work,work.above()))
                for (var r:java.util.List.of(receiver,receiver.east()))
                    for (int choice=0;choice<=1;choice++)
                        for (long signature:new long[]{-72,0,72}) {
                            var q=new LandBook.Request(33,LandBook.Action.DAIRY_ASSIGN,core,w,r,animal,signature,choice);
                            check(offer.matches(q,1099,terms)==signed.equals(q),"dairy request "+q);
                        }
        check(!offer.matches(signed,1100,terms) && !offer.matches(preview,10,terms),"stale dairy approval");
        for (var changed:java.util.List.of(
                new DairyBook.Terms(worker,town,vacancy,worker,work,cow,receiver,1,2000,"A","B","C"),
                new DairyBook.Terms(null,town,vacancy,cow,work,cow,receiver,1,2000,"A","B","C"),
                new DairyBook.Terms(null,town,vacancy,worker,work,cow,receiver,2,2000,"A","B","C"),
                new DairyBook.Terms(null,town,vacancy,worker,work,cow,receiver,1,3000,"A","B","C")))
            check(!offer.matches(signed,1099,changed),"different terms "+changed);
        card.putString("Action","DAIRY_ASSIGN");
        card.putUUID("Order",new UUID(23,1));
        check(!LandBook.dairyResult(preview,card,true),"ambiguous receipt");
        card.remove("Signature");
        check(LandBook.dairyResult(preview,card,true) && LandBook.dairyApproval(preview,card)==null,"accepted dairy order");
        card.putInt("Portion",500);
        check(!LandBook.dairyResult(preview,card,true),"short portion");
        System.out.println("PASS milk book 48 requests, substituted worker, changed milk, cow uses and old order");
    }

    private static void hiring() {
        var work=new BlockPos(145,60,51);
        var roles=java.util.List.of(KeeperBook.Role.ANIMAL,KeeperBook.Role.CHEESE,KeeperBook.Role.COOK);
        check(LandBook.Action.HARVEST_STOP.ordinal()==64 && LandBook.Action.DAIRY_LIST.ordinal()==65,
                "existing land book action numbers");
        for (var role:KeeperBook.Role.values()) {
            int choice=Math.max(0,roles.indexOf(role));
            var parcel=role==KeeperBook.Role.KEEPER?new UUID(2,8):LandBook.NONE;
            for (var action:java.util.List.of(role.list(),role.open(),role.hire())) {
                var request=new LandBook.Request(41,action,work,work,work,parcel,0,choice);
                check(KeeperBook.Role.selected(request)==role,"recruitment role "+role);
            }
        }
        for (int choice:new int[]{-1,0,1,2,3,Integer.MAX_VALUE}) {
            for (var id:java.util.List.of(LandBook.NONE,new UUID(1,1))) {
                var request=new LandBook.Request(41,LandBook.Action.DAIRY_HIRE,work,work,work,id,32,choice);
                boolean valid=choice>=0 && choice<=2 && id.equals(LandBook.NONE);
                try {KeeperBook.Role.selected(request);check(valid,"malformed hiring role");}
                catch (IllegalArgumentException ex) {check(!valid,"valid hiring role");}
            }
        }
        System.out.println("PASS municipal hiring roles, keeper request compatibility and legacy action numbers");
    }

    private static void stopHarvest() {
        var soil=new BlockPos(57,62,1);
        var order=new UUID(18,9);
        var care=new UUID(18,10);
        var field=new Territory.Parcel(new UUID(18,1),new UUID(18,2),new UUID(18,3),new UUID(18,4),
                Territory.Kind.FIELD,Territory.columns(java.util.List.of(soil,soil.east())),1,Territory.State.ACTIVE,null,null,null);
        var inspect=new CompoundTag();
        inspect.putString("Action","INSPECT");
        inspect.putBoolean("Success",true);
        inspect.putBoolean("Field",true);
        inspect.putUUID("Parcel",field.id());
        inspect.putLong("Version",field.version());
        var card=new CompoundTag();
        inspect.put("FieldCare",card);
        card.putBoolean("Dry",true);
        card.putUUID("CareOrder",care);
        card.putUUID("HarvestOrder",order);
        card.putLong("HarvestSoil",soil.asLong());
        card.putLong("HarvestDue",77000L);
        card.putInt("Harvests",3);
        card.putString("Finish","");
        card.putBoolean("CanStop",true);
        card.putLong("HarvestSignature",-99L);
        var action=LandBook.Action.HARVEST_STOP;
        var q=new LandBook.Request(19,action,BlockPos.ZERO,soil,soil,order,-99L,0);
        var offer=new FieldBook.HarvestOffer(field,care,order,soil,-99L,2410);
        for (var point:java.util.List.of(soil,soil.above(),soil.below(),soil.east(),soil.above(2))) {
            card.putLong("Pos",point.asLong());
            check(q.equals(LandBook.stopHarvest(19,BlockPos.ZERO,inspect))==(soil.distManhattan(point)<=1 && point.getX()==soil.getX()),
                    "harvest inspection "+point);
        }
        card.putLong("Pos",soil.asLong());
        for (var key:java.util.List.of("Pos","CareOrder","HarvestOrder","HarvestSoil","HarvestDue","Finish","CanStop","HarvestSignature")) {
            var broken=inspect.copy();
            broken.getCompound("FieldCare").remove(key);
            check(LandBook.stopHarvest(19,BlockPos.ZERO,broken)==null,"missing "+key);
        }
        for (var first:java.util.List.of(soil,soil.east()))
            for (var last:java.util.List.of(soil,soil.east()))
                for (var id:java.util.List.of(order,care))
                    for (int choice=0;choice<=1;choice++)
                        for (long nonce:new long[]{-99,0,1}) {
                            var request=new LandBook.Request(19,action,BlockPos.ZERO,first,last,id,nonce,choice);
                            check(offer.matches(request,2409,field,card)==q.equals(request),"harvest tampering "+request);
                        }
        card.putLong("HarvestDue",89000L);
        check(offer.matches(q,2409,field,card),"revised forecast must not void a harvest stop");
        check(!offer.matches(q,2410,field,card) && !offer.matches(q,0,field.change(field.state(),null,null,null),card),
                "expired or changed land");
        for (String key:java.util.List.of("HarvestOrder","CareOrder","HarvestDue","HarvestSoil","CanStop")) {
            var changed=card.copy();
            if (changed.hasUUID(key)) changed.putUUID(key,field.id());
            else changed.putLong(key,0);
            check(!offer.matches(q,2409,field,changed),"different job "+key);
        }
        var receipt=new CompoundTag();
        receipt.putString("Action",action.name());
        receipt.putBoolean("Success",true);
        receipt.putUUID("Order",order);
        receipt.putLong("Pos",soil.asLong());
        check(LandBook.harvestStopped(q,receipt),"valid harvest receipt");
        receipt.putUUID("Order",care);
        check(!LandBook.harvestStopped(q,receipt),"receipt from another job");
        receipt.putUUID("Order",order);
        receipt.putLong("Pos",soil.east().asLong());
        check(!LandBook.harvestStopped(q,receipt),"receipt from another bed");
        var plot=new FieldAccess.Plot(order,field.town(),field.owner(),field.operator(),BlockPos.ZERO,soil.west(),soil,false);
        var bed=FarmPlan.create(plot,java.util.List.of(soil),3).beds.getFirst();
        check(!bed.canStop() && FieldBook.planting(bed).contains("цикл 1 из 3"),"ordinary planting");
        bed.forecast="Прогноз погоды на поле";
        bed.status="WEATHER";
        check(FieldBook.planting(bed).contains("ждёт подходящей погоды") && FieldBook.planting(bed).contains(bed.forecast),
                "forecast before planting");
        bed.status="FORECAST";
        check(FieldBook.planting(bed).contains("недоступен"),"missing weather model");
        bed.status="READY";
        bed.harvestDue=77000;
        bed.harvests=3;
        for (var crop:java.util.List.of(FieldCrop.TOMATO,FieldCrop.PUMPKIN)) {
            bed.crop=crop;
            bed.phase=FieldLedger.Phase.GROW;
            bed.finish="";
            var active=FieldBook.planting(bed);
            check(bed.canStop() && active.contains(crop.label) && active.contains("доставок 3")
                    && active.contains("по погоде") && active.contains(bed.forecast) && !active.contains("цикл"),"repeating crop");
            bed.phase=FieldLedger.Phase.RETURN;
            bed.finish="STOPPED";
            check(!bed.canStop() && FieldBook.planting(bed).contains("возвращается"),"delivery after stop");
            bed.phase=FieldLedger.Phase.DONE;
            for (var finish:java.util.Map.of("STOPPED","остановлен","DEAD","погибло","LOST","утрачено","WEATHER","не хватит").entrySet()) {
                bed.finish=finish.getKey();
                card.putString("Finish",bed.finish);
                check(LandBook.stopHarvest(19,BlockPos.ZERO,inspect)==null
                        && FieldBook.planting(bed).contains(finish.getValue()),"finished "+finish);
            }
        }
        System.out.println("PASS harvest stop bounds, single bed and order, 48 requests, stale land, delivery, forecast change and both repeating crops");
    }

    private static void planting() {
        var field=new CompoundTag();
        var care=new CompoundTag();
        var parcel=new UUID(18,3);
        var center=new BlockPos(10,41,20);
        var bed=center.east(3);
        field.putString("Action","INSPECT");
        field.putBoolean("Success",true);
        field.putBoolean("Field",true);
        field.putUUID("Parcel",parcel);
        field.putLong("Version",12);
        care.putLong("Pos",bed.asLong());
        field.put("FieldCare",care);
        var review=new CompoundTag();
        review.putString("Action","PLANT_QUOTE");
        review.putBoolean("Success",true);
        review.putUUID("Parcel",parcel);
        review.putLong("Version",12);
        review.putLong("Pos",bed.asLong());
        review.putLong("Work",center.above().asLong());
        review.putString("Estimate","Урожай в свой сундук");
        review.putLong("Signature",-550);
        for (int n=1;n<=16;n++) {
            var q=LandBook.plantQuote(14,center,field,n);
            check(new LandBook.Request(14,LandBook.Action.PLANT_QUOTE,center,bed,bed,parcel,12,n).equals(q),"plant quote");
            review.putInt("Cycles",n);
            for (int count=1;count<=LandBook.PLANT_BEDS;count++) {
                review.putInt("Beds",count);
                var sign=LandBook.plantApproval(q,review);
                check(new LandBook.Request(14,LandBook.Action.PLANT_ASSIGN,center,bed,bed,parcel,-550,n).equals(sign),
                        "plant approval");
            }
        }
        check(LandBook.plantQuote(14,center,field,0)==null && LandBook.plantQuote(14,center,field,17)==null,
                "plant cycle bounds");
        var q=LandBook.plantQuote(14,center,field,16);
        var preferred=LandBook.plantQuote(14,center,field,16,true);
        check(LandBook.plantApproval(preferred,review)==null,"preference must be quoted");
        review.putBoolean("PreferGrain",true);
        check(LandBook.plantApproval(q,review)==null,"substituted policy");
        var signed=LandBook.plantApproval(preferred,review);
        check(signed!=null && LandBook.grainFirst(signed.choice()) && LandBook.harvests(signed.choice())==16,
                "grain policy bound to quote");
        var surplus=LandBook.plantQuote(14,center,field,16,true,true);
        check(LandBook.plantApproval(surplus,review)==null,"no implicit sale");
        review.putBoolean("Surplus",true);
        check(LandBook.plantApproval(preferred,review)==null,"substituted sale");
        var sale=LandBook.plantApproval(surplus,review);
        check(sale!=null && LandBook.surplus(sale.choice()) && LandBook.grainFirst(sale.choice())
                && LandBook.harvests(sale.choice())==16 && LandBook.harvests(129)>16,"signed sale");
        review.remove("Surplus");
        review.remove("PreferGrain");
        field.putString("Action","FIELD_FORECAST");
        field.putLong("Pos",bed.asLong());
        check(q.equals(LandBook.plantQuote(14,center,field,16)),"forecast origin");
        field.putLong("Pos",bed.east().asLong());
        check(LandBook.plantQuote(14,center,field,16)==null,"forecast changed point");
        for (String key:java.util.List.of("Action","Success","Parcel","Version","Work","Pos","Beds","Cycles","Estimate","Signature")) {
            var invalid=review.copy();
            invalid.remove(key);
            check(LandBook.plantApproval(q,invalid)==null,"incomplete planting offer "+key);
        }
        for (String key:java.util.List.of("Beds","Cycles","Version","Pos","Signature")) {
            var invalid=review.copy();
            if (key.equals("Beds")) invalid.putInt(key,LandBook.PLANT_BEDS+1);
            else if (key.equals("Cycles")) invalid.putInt(key,15);
            else invalid.putLong(key,0);
            check(LandBook.plantApproval(q,invalid)==null,"stale planting offer "+key);
        }
        review.putString("Action","PLANT_ASSIGN");
        review.remove("Signature");
        check(!LandBook.plantResult(q,review,true),"missing order");
        review.putUUID("Order",new UUID(18,4));
        check(LandBook.plantResult(q,review,true) && LandBook.plantApproval(q,review)==null,"receipt reused");
        System.out.println("PASS planting map and forecast, 2304 choices, malformed requests blocked");
    }

    private static void cheese() {
        var core=new BlockPos(-500,72,540);
        var work=core.east(7);
        var barrel=work.north(3);
        UUID worker=new UUID(18,33),order=new UUID(18,34);
        var raw=new CompoundTag();
        raw.putString("Action","CHEESE_LIST");
        raw.putBoolean("Success",true);
        raw.putUUID("Worker",worker);
        raw.putLong("Work",work.asLong());
        var rows=new net.minecraft.nbt.ListTag();
        raw.put("Barrels",rows);
        check(new LandBook.Request(41,LandBook.Action.CHEESE_LIST,core,work,work,LandBook.NONE,0,0)
                .equals(CheesePage.list(41,core,work)),"cheese list request");
        check(CheesePage.read(work,raw).barrels().isEmpty() && CheesePage.read(work.east(),raw)==null,"empty or wrong station");
        var busy=new CompoundTag();
        busy.putLong("Pos",barrel.east().asLong());
        busy.putInt("Count",1);
        busy.putString("Reason","Занята");
        rows.add(busy);
        var ready=new CompoundTag();
        ready.putLong("Pos",barrel.asLong());
        ready.putString("Reason","");
        rows.add(ready);
        for (int count:new int[]{1,2}) {
            ready.putInt("Count",count);
            var view=CheesePage.read(work,raw);
            check(!view.active() && view.select(41,core,0)==null && view.select(41,core,2)==null,"occupied or missing barrel");
            var selected=view.select(41,core,1);
            check(new LandBook.Request(41,LandBook.Action.CHEESE_QUOTE,core,work,barrel,worker,0,0)
                    .equals(selected.quote()),"select exact barrel");
            var quote=raw.copy();
            quote.remove("Barrels");
            quote.putString("Action","CHEESE_QUOTE");
            quote.putLong("Receiver",barrel.asLong());
            quote.putInt("Count",count);
            quote.putLong("Signature",-952);
            quote.putString("Estimate","Смета сервера");
            check(new LandBook.Request(41,LandBook.Action.CHEESE_ASSIGN,core,work,barrel,worker,-952,0)
                    .equals(selected.approval(quote)),"sign exact batch");
            for (String key:quote.getAllKeys()) {
                var invalid=quote.copy();
                invalid.remove(key);
                check(selected.approval(invalid)==null,"incomplete cheese quote "+key);
            }
            for (String key:java.util.List.of("Worker","Receiver","Work","Signature","Count","Estimate")) {
                var stale=quote.copy();
                switch (key) {
                    case "Worker" -> stale.putUUID(key,order);
                    case "Count" -> stale.putInt(key,3-count);
                    case "Estimate" -> stale.putString(key," ");
                    default -> stale.putLong(key,0);
                }
                check(selected.approval(stale)==null,"changed cheese quote "+key);
            }
            var receipt=quote.copy();
            receipt.putString("Action","CHEESE_ASSIGN");
            receipt.putUUID("Order",order);
            receipt.putString("Status","Принято");
            check(!selected.accepted(receipt),"ambiguous cheese receipt");
            receipt.remove("Signature");
            receipt.remove("Estimate");
            check(selected.accepted(receipt) && selected.approval(receipt)==null,"receipt reused as cheese quote");
            receipt.putInt("Count",3-count);
            check(!selected.accepted(receipt),"wrong amount");
        }
        raw.putUUID("Order",order);
        raw.putString("Status","Проверка");
        for (String phase:java.util.List.of("PICKUP","SEAL","WAIT","FINISH","CLOTH","CURDS","DELIVER","HELD")) {
            raw.remove("Barrels");
            raw.putString("Phase",phase);
            var active=CheesePage.read(work,raw);
            check(active.active() && order.equals(active.order()) && active.select(41,core,0)==null,"busy stage "+phase);
            raw.put("Barrels",rows);
            check(CheesePage.read(work,raw)==null,"premature batch "+phase);
        }
        raw.putString("Phase","DONE");
        var done=CheesePage.read(work,raw);
        check(!done.active() && done.select(41,core,1)!=null && done.order().equals(order),"new batch after delivery");
        rows.add(ready.copy());
        check(CheesePage.read(work,raw)==null,"duplicate barrel");
        System.out.println("PASS cheese book both batch sizes, signature and receipt binding, eight busy stages, re-order after delivery");
    }

    private static void tax() {
        var town=UUID.randomUUID();
        var pos=BlockPos.ZERO;
        String key="FrontierIndependentTaxBps";
        var data=new CompoundTag();
        var initial=FarmTax.read(data,8);
        check(initial.current()==1000 && initial.next()==-1 && data.isEmpty(),"market without setup");
        for (int legacy:new int[]{0,1,1000,7299,10000}) {
            for (int percent=0;percent<=100;percent++) {
                var tag=new CompoundTag();
                tag.putInt(key,legacy);
                var rates=FarmTax.read(tag,42);
                check(rates.current()==legacy,"legacy tax");
                var offer=new FarmTax.Offer(town,rates,17,2000);
                var q=new LandBook.Request(2,LandBook.Action.FARM_TAX_SET,pos,pos,pos,LandBook.NONE,17,percent);
                check(offer.matches(q,town,rates,1999) && !offer.matches(q,town,rates,2000)
                        && !offer.matches(q,UUID.randomUUID(),rates,1999),"tax signature");
                rates.schedule(tag,percent*100);
                check(FarmTax.read(tag.copy(),42).current()==legacy,"no retroactive tax");
                var next=FarmTax.read(tag.copy(),43);
                check(next.current()==percent*100 && next.next()==-1 && !offer.matches(q,town,next,1999),"next period");
                next.schedule(tag,0);
                check(FarmTax.read(tag,43).current()==percent*100 && FarmTax.read(tag,45).current()==0,"reschedule");
            }
        }
        initial.schedule(data,0);
        FarmTax.read(data,8).schedule(data,1000);
        check(FarmTax.read(data,8).next()==-1 && FarmTax.read(data,9).current()==1000,"cancel change");
        for (int bps:new int[]{-1,10001}) {
            data.putInt(key,bps);
            try {FarmTax.read(data,0);throw new AssertionError("corrupt rate");}
            catch (IllegalArgumentException | IllegalStateException expected) {}
        }
        System.out.println("PASS tax default, legacy, 505 rate changes, no retroactivity, stale signature, corrupt rates");
    }

    public static void main(String[] args) throws Exception {
        cheese();
        tax();
        planting();
        stopHarvest();
        hiring();
        dairy();
        pens();
        milkTypes();
        var empty=new Territory(null);
        var id=new UUID(11,21);
        var p=new BlockPos(63,0,63);
        check(empty.previewFirst(id,p,BlockPos.ZERO)==4096 && !empty.bounded(id)
                && !empty.isDirty(),"preview changed map");
        empty.found(id,p,BlockPos.ZERO);
        var other=new UUID(12,21);
        try {
            empty.previewFirst(other,p,p.east());
            throw new AssertionError("overlap");
        } catch (IllegalArgumentException denied) {
            check(!empty.bounded(other),"second owner");
        }
        System.out.println("PASS first boundary preview, 4096 free cells, overlapping owner blocked");
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var a=new BlockPos(-29999999,-64,29999999);
            var b=new BlockPos(187,319,-814);
            for (var action:LandBook.Action.values()) {
                var q=new LandBook.Request(123,action,BlockPos.ZERO,a,b,new UUID(-1,4),Long.MAX_VALUE,4096);
                LandBook.Request.CODEC.encode(buf,q);
                check(q.equals(LandBook.Request.CODEC.decode(buf)) && !buf.isReadable(),action.name());
            }
            var care=new CompoundTag();
            care.putString("Action","CARE_QUOTE");
            care.putBoolean("Success",true);
            care.putUUID("Farmer",id);
            var corner=p.east(3);
            care.putLong("First",corner.asLong());
            care.putLong("Last",p.asLong());
            care.putLongArray("CareBeds",new long[]{p.east().asLong(),corner.asLong()});
            care.putInt("Gaps",2);
            care.putInt("Outside",0);
            care.putLong("Valve",p.asLong());
            care.putLong("Work",p.above().asLong());
            care.putString("Estimate","Готово");
            care.putLong("Signature",-121L);
            var reachable=reachable();
            for (int low=0;low<=100;low++) for (int high=low;high<=100;high++) {
                var range=new LandBook.Moisture(low,high);
                check(reachable.contains(range),"unreachable range "+range);
                int bounds=range.pack();
                care.putInt("Bounds",bounds);
                var sign=LandBook.careApproval(14,care);
                check(sign!=null && sign.choice()/101==low && sign.choice()%101==high
                        && sign.equals(new LandBook.Request(14,LandBook.Action.CARE_ASSIGN,p,corner,p,id,-121L,bounds)),
                        "care approval "+low+" "+high);
            }
            for (String key:java.util.List.of("Action","Success","Farmer","First","Last","Valve","Work","Estimate","Signature","Bounds","CareBeds","Gaps","Outside")) {
                var invalid=care.copy();
                invalid.remove(key);
                check(LandBook.careApproval(14,invalid)==null,"incomplete field review "+key);
            }
            for (var cells:new long[][]{{},{p.asLong()},{p.asLong(),p.asLong()},{p.east().asLong(),p.west().asLong()}}) {
                var invalid=care.copy();
                invalid.putLongArray("CareBeds",cells);
                check(LandBook.careApproval(14,invalid)==null,"bad bed list");
            }
            for (int invalid:new int[]{Integer.MIN_VALUE,-1,101,10201,Integer.MAX_VALUE}) {
                care.putInt("Bounds",invalid);
                check(LandBook.careApproval(14,care)==null,"invalid field bounds "+invalid);
            }
            System.out.println("PASS field review 5151 reachable hydration ranges, incomplete and invalid approvals blocked");
            var card=new CompoundTag();
            card.putLong("Pos",a.asLong());
            card.putLong("Anchor",b.asLong());
            card.putLong("Signature",-11L);
            card.putUUID("Town",id);
            card.putBoolean("Enable",false);
            check(LandBook.deviceRequest(14,card,true)==null,"existing grant cannot offer irrigation");
            check(LandBook.deviceRequest(14,card,false).action()==LandBook.Action.DISCONNECT_NETWORK,"revoke grant");
            card.putBoolean("CanDesignate",true);
            for (var dedicated:new boolean[]{false,true}) {
                card.putBoolean("Dedicated",dedicated);
                var action=dedicated?LandBook.Action.CLEAR_IRRIGATION:LandBook.Action.SET_IRRIGATION;
                var q=new LandBook.Request(14,action,a,a,b,id,-11L,0);
                check(q.equals(LandBook.deviceRequest(14,card,true)),"wrong designation");
                for (String key:java.util.List.of("Pos","Anchor","Town","Signature","Enable","Dedicated","CanDesignate")) {
                    var partial=card.copy();
                    partial.remove(key);
                    check(LandBook.deviceRequest(14,partial,true)==null,"incomplete tank card "+key);
                }
            }
            card.putBoolean("CanDesignate",false);
            check(LandBook.deviceRequest(14,card,true)==null,"designation unavailable");
            card.putBoolean("Enable",true);
            card.putBoolean("CanDesignate",true);
            check(LandBook.deviceRequest(14,card,true)==null,"unconnected tank");
            check(LandBook.deviceRequest(14,card,false).action()==LandBook.Action.CONNECT_NETWORK,"connect tank");
            card.putBoolean("Enable",false);
            card.putLong("Signature",0L);
            check(LandBook.deviceRequest(14,card,true)==null,"missing signature");
            System.out.println("PASS tank card, separate designation, release, unavailable and incomplete requests");
            var data=new CompoundTag();
            byte[] cells=new byte[LandBook.SIDE*LandBook.SIDE];
            for (int i=0;i<cells.length;i++) cells[i]=(byte)(i%17);
            data.putByteArray("Cells",cells);
            data.putInt("Area",4096);data.putInt("Budget",4);
            data.putUUID("Finding",new UUID(2,-3));
            data.putString("Message","Общий проход защищён");
            var page=new LandBook.Page(123,data);
            LandBook.Page.CODEC.encode(buf,page);
            check(page.equals(LandBook.Page.CODEC.decode(buf)) && !buf.isReadable(),"page");
            check(LandBook.galleryToken(data).equals(LandBook.NONE),"inspection is not approval");
            var token=UUID.randomUUID();
            data.putString("Action","YARD");
            data.putBoolean("Success",true);
            data.putBoolean("Yard",true);
            data.putInt("Issues",0);
            data.putUUID("GalleryToken",token);
            data.putLongArray("Gallery",new long[8]);
            check(LandBook.galleryToken(data).equals(LandBook.NONE),"duplicate slots");
            data.putLongArray("Gallery",java.util.stream.LongStream.range(1,8).toArray());
            check(LandBook.galleryToken(data).equals(LandBook.NONE),"incomplete gallery");
            data.putLongArray("Gallery",java.util.stream.LongStream.range(1,9).toArray());
            LandBook.Page.CODEC.encode(buf,page);
            var received=LandBook.Page.CODEC.decode(buf).data();
            check(LandBook.galleryToken(received).equals(token),"lost review token");
            for (var key:java.util.List.of("Success","Issues","Gallery","GalleryToken","Yard","Action")) {
                var invalid=received.copy();
                invalid.remove(key);
                check(LandBook.galleryToken(invalid).equals(LandBook.NONE),key);
            }
            received.putInt("Issues",1);
            check(LandBook.galleryToken(received).equals(LandBook.NONE),"unresolved conflicts");
            received.putInt("Issues",0);
            received.putBoolean("Registered",true);
            check(LandBook.galleryToken(received).equals(LandBook.NONE),"already approved");
            System.out.println("PASS gallery eight unique locations and token, reject duplicate, incomplete, conflict, registered");
            var hire=new SettlementRoster.Resident(UUID.randomUUID(),UUID.randomUUID(),SettlementRoster.Phase.HIRED,-1,50);
            var offer=new AdvanceBook.Offer(hire.npc(),hire.vacancy(),50,-8,1200,64);
            for (int n:new int[]{Integer.MIN_VALUE,-1,0,1,2,6,63,64,65,Integer.MAX_VALUE}) {
                var request=new LandBook.Request(1,LandBook.Action.ADVANCE,a,a,b,hire.npc(),-8,n);
                check(offer.matches(request,hire,1199)==(n>=1 && n<=64),"amount "+n);
                check(!offer.matches(request,hire,1200),"expiry");
                check(!offer.matches(request,null,1100),"missing worker");
                check(!offer.matches(request,new SettlementRoster.Resident(hire.npc(),hire.vacancy(),hire.phase(),-1,51),1100),"rehire");
                check(!offer.matches(request,new SettlementRoster.Resident(hire.npc(),UUID.randomUUID(),hire.phase(),-1,50),1100),"other job");
                check(!offer.matches(request,new SettlementRoster.Resident(hire.npc(),hire.vacancy(),SettlementRoster.Phase.RETIRING,-1,50),1100),"retired");
            }
            for (var action:java.util.List.of(LandBook.Action.ADVANCE,LandBook.Action.ADVANCE_REVIEW))
                for (long nonce:new long[]{-8,0,42}) for (UUID person:java.util.List.of(hire.npc(),UUID.randomUUID())) {
                    var q=new LandBook.Request(1,action,a,a,b,person,nonce,2);
                    check(offer.matches(q,hire,100)==(action==LandBook.Action.ADVANCE && nonce==-8
                            && person.equals(hire.npc())),"unsigned or wrong employee");
                }
            System.out.println("PASS advance signature, hire, recipient, time and amount bounds");
            for (long coins=0;coins<=36;coins++) for (long price=3;price<=18;price+=3)
                for (long claims=0;claims<=24;claims+=6)
                    check(KitchenPurchase.covered(coins,price,claims)==(coins>=price+claims),"refund priority");
            check(!KitchenPurchase.covered(Long.MAX_VALUE,Long.MAX_VALUE,1),"overflow");
            System.out.println("PASS land book "+LandBook.Action.values().length+" actions and "+cells.length+" cells");
        } finally { buf.release(); }
        oldWorld(Path.of(args[0]));
        oldSurvey(Path.of(args[0]));
    }
}
