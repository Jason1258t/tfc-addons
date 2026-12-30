package frontier;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.InflaterInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.world.phys.Vec3;

/** Read-only, stopped stand worlds only. Reject unavailable chunks and unsupported region encodings. */
final class HomeDiskChecks {
    static final BlockPos BASE=new BlockPos(1600,200,1600), CORE=BASE.offset(6,1,11),
            WORK=BASE.offset(12,0,3), TILL=BASE.offset(2,0,4), SITE=BASE.offset(15,0,3);
    private static final HomePlan OAK=new HomePlan(BASE.offset(26,0,2),Direction.WEST,"oak",false,6),
            BIRCH=new HomePlan(BASE.offset(30,0,9),Direction.SOUTH,"birch",true,4);
    private static final BlockPos FIRST=BASE.offset(22,0,3), SECOND=BASE.offset(22,0,5),
            OLD_HEAD=BASE.offset(21,0,4), COOK_HEAD=BASE.offset(21,0,7);
    private static final UUID OWNER=new UUID(5,1), D4=UUID.fromString("ca67372d-1a5b-493c-a52c-93a06082cdb8"),
            YARD=UUID.fromString("1835673a-9ebf-4699-9451-2ef7319963f6"),
            COOK=UUID.fromString("285b48f3-47c5-49b4-967b-25fc0f7e61fc"),
            COOK_JOB=UUID.fromString("0578cd59-a677-4eac-b7cc-1d817058708c");
    private final Path world;
    private final Map<Long,CompoundTag> chunks=new HashMap<>();
    HomeDiskChecks(Path world){this.world=world;}

    static void check(boolean ok,String message) {if(!ok) throw new AssertionError(message);}

    CompoundTag chunk(BlockPos p) throws Exception {
        int x=p.getX()>>4,z=p.getZ()>>4;
        long key=BlockPos.asLong(x,0,z);
        if (chunks.containsKey(key)) return chunks.get(key);
        var chunk=region("region",x,z);
        check(chunk!=null && chunk.getInt("xPos")==x && chunk.getInt("zPos")==z,"missing or shifted chunk "+x+" "+z);
        chunks.put(key,chunk);
        return chunk;
    }

    private CompoundTag region(String folder,int x,int z) throws Exception {
        var path=world.resolve(folder+"/r."+(x>>5)+"."+(z>>5)+".mca");
        try (var file=new RandomAccessFile(path.toFile(),"r")) {
            file.seek(4L*((x&31)+32*(z&31)));
            int loc=file.readInt();
            if (loc==0) return null;
            check((loc>>>8)>=2,"invalid chunk "+x+" "+z);
            file.seek((loc>>>8)*4096L);
            int length=file.readInt()-1;
            check(length>0 && length<=(loc&255)*4096-5 && file.readByte()==2,"expected inline zlib");
            var bytes=new byte[length];
            file.readFully(bytes);
            try(var in=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes)))) {
                return NbtIo.read(in,NbtAccounter.create(32L<<20));
            }
        }
    }

    /** The yard and both approaches are in these four chunks. Entity regions are separate from block palettes. */
    Map<UUID,CompoundTag> entities() throws Exception {
        // Original HOME18 worlds predate Classic. Pin the expected generation at fixture creation.
        var model=System.getProperty("homeNpcModel","villager");
        check(Set.of("villager","humanoid").contains(model),"unknown HOME18 NPC generation");
        var expected="easy_npc:"+model;
        var npcs=new HashMap<UUID,CompoundTag>();
        for(int x=100;x<=101;x++) for(int z=99;z<=100;z++) {
            var chunk=region("entities",x,z);
            if(chunk==null) continue;
            check(Arrays.equals(chunk.getIntArray("Position"),new int[]{x,z}),"shifted entity chunk");
            for(var elem:chunk.getList("Entities",Tag.TAG_COMPOUND)) {
                var tag=(CompoundTag)elem;
                if(tag.getString("id").equals(expected)) {
                    var uuid=tag.getUUID("UUID");
                    check(npcs.put(uuid,tag)==null,"duplicate resident "+uuid);
                }
            }
        }
        return npcs;
    }

    static Vec3 location(Map<UUID,CompoundTag> npcs,UUID npc,BlockPos room) {
        var n=npcs.get(npc);
        check(n!=null && n.getFloat("Health")>0 && n.getBoolean("PersistenceRequired"),"missing resident "+npc);
        var marker=new VisitorIdentity(npc,OWNER,"minecraft:overworld",CORE).marker();
        check(marker.toString().equals(n.getString("CustomIdentifier")),"foreign NPC "+npc);
        var home=n.getCompound("Navigation").getCompound("Home");
        check(room.equals(new BlockPos(home.getInt("X"),home.getInt("Y"),home.getInt("Z"))),"wrong NPC home "+home);
        var pos=n.getList("Pos",Tag.TAG_DOUBLE);
        check(pos.size()==3,"missing NPC position "+npc);
        return new Vec3(pos.getDouble(0),pos.getDouble(1),pos.getDouble(2));
    }

    CompoundTag state(BlockPos p) throws Exception {
        for(var elem:chunk(p).getList("sections",Tag.TAG_COMPOUND)) {
            var section=(CompoundTag)elem;
            if (section.getByte("Y")!=(p.getY()>>4)) continue;
            var states=section.getCompound("block_states");
            var palette=states.getList("palette",Tag.TAG_COMPOUND);
            if (palette.size()==1) return palette.getCompound(0);
            int bits=Math.max(4,32-Integer.numberOfLeadingZeros(palette.size()-1));
            int per=64/bits,i=(p.getY()&15)*256+(p.getZ()&15)*16+(p.getX()&15);
            long[] packed=states.getLongArray("data");
            check(!palette.isEmpty() && packed.length==(4096+per-1)/per,"palette "+p);
            int index=(int)(packed[i/per]>>>(bits*(i%per)))&((1<<bits)-1);
            check(index<palette.size(),"palette index "+p);
            return palette.getCompound(index);
        }
        throw new AssertionError("section "+p);
    }

    CompoundTag blockEntity(BlockPos p,String id) throws Exception {
        check(state(p).getString("Name").equals(id),"block "+p+" "+id);
        for (var elem:chunk(p).getList("block_entities",Tag.TAG_COMPOUND)) {
            var t=(CompoundTag)elem;
            if(t.getInt("x")==p.getX() && t.getInt("y")==p.getY() && t.getInt("z")==p.getZ()
                    && t.getString("id").equals(id)) return t;
        }
        throw new AssertionError("missing "+id+" "+p);
    }

    CompoundTag chest(BlockPos p) throws Exception {
        return blockEntity(p,"minecraft:chest");
    }

    int coins(BlockPos p) throws Exception {
        int value=0;
        for(var tag:chest(p).getList("Items",Tag.TAG_COMPOUND)) {
            var s=(CompoundTag)tag;
            int k=PayrollPlan.denomination(s.getString("id"));
            check(k>=0 && s.getInt("count")>0,"not money "+s);
            value=Math.addExact(value,Math.toIntExact(PayrollPlan.VALUES[k]*s.getInt("count")));
        }
        return value;
    }

    boolean air(BlockPos p) throws Exception { return state(p).getString("Name").equals("minecraft:air"); }

    private static void collision(Territory land,SettlementRoster.Town town,HomePlan plan,UUID conflict) {
        try {
            land.reserveHome(town.id(),town.owner(),plan);
            throw new AssertionError("overlapping home accepted "+plan);
        } catch (IllegalArgumentException ex) {
            check(ex.getMessage().contains(conflict.toString()),"unexpected refusal "+ex.getMessage());
        }
    }

    /** Model ground-level access, excluding both completed decks and the four new work/bed cells. */
    private void paths(Territory land,SettlementRoster.Town town) throws Exception {
        var blocked=new HashSet<>(List.of(FIRST,SECOND,OLD_HEAD,OLD_HEAD.west()));
        for (var plan:List.of(OAK,BIRCH)) for (var step:plan.drawing())
            if (step.pos().getY()==BASE.getY()) blocked.add(step.pos());
        var edge=BASE.offset(18,0,0);
        check(land.at(edge).id().equals(land.yard(CORE)) && state(edge).getString("Name").equals("tfc:rock/cobble/andesite")
                && air(edge.above()) && air(edge.above(2)) && edge.east().equals(OAK.approach()),"D4 east exit");
        // Walk from the stock gallery towards the eastern edge, then one block down to the road approach.
        for(int x=5;x<=18;x++) {
            var p=BASE.offset(x,0,0);
            check(land.at(p).id().equals(land.yard(CORE)) && air(p.above()) && air(p.above(2))
                    && state(p).getString("Name").startsWith("tfc:rock/"),"D4 gallery access "+p);
        }
        check(air(edge.east()) && air(edge.east().above()) && state(edge.east().below()).getString("Name").equals("minecraft:stone"),
                "obstructed entrance");
        var distances=new HashMap<BlockPos,Integer>();
        var queue=new ArrayDeque<BlockPos>();
        queue.add(edge.east());
        distances.put(edge.east(),0);
        while (!queue.isEmpty()) {
            var p=queue.removeFirst();
            for(var d:Direction.Plane.HORIZONTAL) {
                var q=p.relative(d);
                if (q.getX()<edge.getX()+1 || distances.containsKey(q) || !land.inside(town.id(),q)
                        || blocked.contains(q) || !air(q) || !air(q.above())
                        || !state(q.below()).getString("Name").equals("minecraft:stone")) continue;
                distances.put(q,distances.get(p)+1);
                queue.add(q);
            }
        }
        for(var box:List.of(FIRST,SECOND)) check(distances.containsKey(box.east()),"no chest access "+box);
        for (var plan:List.of(OAK,BIRCH)) {
            check(distances.containsKey(plan.approach()),"disconnected road "+plan);
            var stands=HomeBuild.perimeter(plan).stream().filter(distances::containsKey).toList();
            var installed=new HashSet<BlockPos>();
            for (var piece:plan.drawing()) {
                var p=piece.pos();
                var parts=new ArrayList<HomePlan.Part>();
                parts.add(new HomePlan.Part(p,null));
                if (piece.item().equals("minecraft:white_bed")) parts.add(new HomePlan.Part(plan.head(),null));
                if (p.equals(plan.door())) parts.add(new HomePlan.Part(p.above(),null));
                var step=new HomePlan.Step(piece.item(),parts,piece.face());
                check(stands.stream().anyMatch(q->HomeBuild.safeStop(Vec3.atBottomCenterOf(q).add(0,1.60,0),step)),
                        "no reachable work position "+p);
                for (var part:parts) installed.add(part.pos());
            }
            for (int d=-plan.road();d<=3;d++) {
                var p=plan.door().relative(plan.front(),-d);
                check(installed.contains(p.below()) && (d==0 || !installed.contains(p) && !installed.contains(p.above())),
                        "internal obstruction "+p);
            }
            check(plan.room().distManhattan(plan.head())==1 && plan.room().equals(plan.door().relative(plan.front(),-3)),
                    "wrong bedside");
            System.out.println("PASS D4 approach "+plan.approach().subtract(BASE)+" flatSteps="+distances.get(plan.approach())
                    +" reachableStops="+stands.size()+" reachableSteps="+plan.drawing().size());
        }
    }

    private void yard(Territory land,SettlementJournal journal,SettlementRoster.Town town) throws Exception {
        var data=world.resolve("data");
        var survey=LandSurvey.load(HomeBookChecks.read(data,"land_survey"));
        var zones=MarketZoneRegistry.load(HomeBookChecks.read(data,"market_zones"),null);
        var stalls=MarketStallRegistry.load(HomeBookChecks.read(data,"market_stalls"),null);
        check(zones.zoneAt(CORE)!=null && !stalls.claims().isEmpty() && !survey.quarantined(),"D4 land records");
        continuity(land,journal,town,entities(),2,404);
        var yard=land.parcel(land.yard(CORE));
        var all=new HashSet<BlockPos>();
        for(var plan:List.of(OAK,BIRCH)) {
            var cells=plan.layout();
            var claims=new WarehouseSite(cells);
            claims.map(land,survey,journal.roster,town.id(),cells,null);
            check(claims.report(cells).clear(),"outside land or conflicting claim");
            int floor=0;
            for(var cell:cells) {
                var p=cell.pos();
                check(all.add(p) && !journal.roster.claimed(p.asLong()) && !zones.protectedAt(p)
                        && stalls.claimAt(p)==null,"occupied "+p);
                boolean support=p.getY()<BASE.getY();
                if (support) floor++;
                check(support ? state(p).getString("Name").equals("minecraft:stone") : air(p),"obstruction "+p);
            }
            if (plan.panes()) for (var piece:plan.drawing()) if (piece.item().equals("minecraft:glass_pane"))
                check(air(piece.pos().east()) && air(piece.pos().west()),"unexpected pane neighbour");
            check(floor==26+3*plan.road(),"support count");
            System.out.println("PASS D4 "+plan+" stone="+floor+" air="+(cells.size()-floor));
        }
        for(var p:List.of(FIRST,SECOND,OLD_HEAD,OLD_HEAD.west())) {
            check(land.inside(town.id(),p) && air(p) && air(p.above()) && state(p.below()).getString("Name").equals("minecraft:stone"),
                    "missing new workstation or bed access "+p);
            for (int y=-1;y<=1;y++) {
                var q=p.above(y);
                check(!all.contains(q) && land.at(q)==null && survey.at(q)==null && !journal.roster.claimed(q.asLong())
                        && !zones.protectedAt(q) && stalls.claimAt(q)==null,"claimed fixture "+q);
            }
        }
        paths(land,town);
        var snapshot=land.save(new CompoundTag(),null);
        collision(land,town,new HomePlan(OAK.corner(),OAK.front(),"oak",false,7),yard.id());
        var first=land.reserveHome(town.id(),town.owner(),OAK);
        var second=land.reserveHome(town.id(),town.owner(),BIRCH);
        collision(land,town,new HomePlan(OAK.corner().west(),Direction.WEST,"oak",false,5),first);
        collision(land,town,new HomePlan(BIRCH.corner(),Direction.SOUTH,"oak",false,3),second);
        var image=land.save(new CompoundTag(),null);
        for (boolean firstOnly:new boolean[]{true,false}) {
            var copy=Territory.load(null,image.copy());
            check(!copy.quarantined() && copy.homes(town.id(),town.owner()).equals(Map.of(first,OAK,second,BIRCH))
                    && copy.parcel(yard.id()).equals(yard),"D4 bookings");
            var keep=firstOnly?first:second;
            copy.cancelHome(firstOnly?second:first,town.owner());
            copy=Territory.load(null,copy.save(new CompoundTag(),null));
            check(copy.at((firstOnly?OAK:BIRCH).end()).id().equals(keep)
                    && copy.at((firstOnly?BIRCH:OAK).end())==null,"independent release");
            copy.cancelHome(keep,town.owner());
            check(copy.save(new CompoundTag(),null).equals(snapshot),"changed unrelated NBT");
        }
        snapshot.putString("Dimension","minecraft:overworld");
        check(snapshot.equals(HomeBookChecks.read(data,"territory")),"source map changed");
        System.out.println("PASS D4 two independent bookings, yard and road collisions denied, original map restored in memory");
    }

    private void continuity(Territory land,SettlementJournal journal,SettlementRoster.Town town,
                            Map<UUID,CompoundTag> npcs,long turnover,long day) throws Exception {
        var core=blockEntity(CORE,"frontier:factoria_core");
        check(town.id().equals(D4) && town.owner().equals(OWNER) && YARD.equals(land.yard(CORE))
                && land.parcel(YARD).cells().size()==1521 && land.parcel(YARD).state()==Territory.State.ACTIVE
                && land.parcel(YARD).town().equals(D4) && land.parcel(YARD).owner().equals(town.owner())
                && core.getUUID("Owner").equals(town.owner()) && core.getLong("PostAnchor")==BASE.offset(4,0,12).asLong()
                && core.getString("PostFront").equals("south") && town.treasury()==TILL.asLong(),"D4 title or core");
        check(core.getLong("Turnover")==turnover,"D4 expected "+turnover+" trades, saw "+core.getLong("Turnover"));
        var level=NbtIo.readCompressed(world.resolve("level.dat"),NbtAccounter.create(32L<<20)).getCompound("Data");
        var phase=ResidentRoutinePolicy.get().phase(level.getLong("DayTime"));
        check(phase.day()==day && phase.activity()==(turnover==2?ResidentRoutinePolicy.Activity.WORK:ResidentRoutinePolicy.Activity.REST),
                "unexpected calendar "+phase);
        var cook=town.residence(COOK);
        var pay=journal.book.account(COOK);
        check(town.municipal(COOK,COOK_JOB) && cook.profession().equals("cook") && cook.bed()==COOK_HEAD.asLong()
                && cook.work()==BASE.offset(25,0,3).asLong() && cook.workBlock().equals(state(BlockPos.of(cook.work())).getString("Name"))
                && pay!=null && pay.settledDay()==day && pay.owed()==0 && pay.paidTotal()==(day==404?64:128),
                "D4 cook "+cook+" "+pay);
        check(!journal.book.held(CORE.asLong()) && journal.book.accounts(CORE.asLong()).size()==(turnover==2?1:3)
                && journal.book.writtenOff(CORE.asLong())==0,"payroll held or unexpected employees");
        bed(COOK_HEAD);
        location(npcs,COOK,COOK_HEAD.north());
    }

    void expect(BlockPos p,String name,Map<String,String> properties) throws Exception {
        var block=state(p);
        check(block.getString("Name").equals(name),"expected "+name+" at "+p+" saw "+block);
        for (var entry:properties.entrySet())
            check(block.getCompound("Properties").getString(entry.getKey()).equals(entry.getValue()),
                    "expected "+entry+" at "+p+" saw "+block);
    }

    void bed(BlockPos head) throws Exception {
        bed(head,Direction.EAST);
    }

    void bed(BlockPos head,Direction facing) throws Exception {
        var bed=state(head).getString("Name");
        check(bed.endsWith("_bed"),"bed missing "+head);
        expect(head,bed,Map.of("part","head","facing",facing.getSerializedName()));
        expect(head.relative(facing.getOpposite()),bed,Map.of("part","foot","facing",facing.getSerializedName()));
    }

    static void hammer(CompoundTag box,int damage) {
        var stock=box.getList("Items",Tag.TAG_COMPOUND);
        var hammer=stock.getCompound(0);
        check(stock.size()==1 && hammer.contains("Slot",Tag.TAG_BYTE) && hammer.getByte("Slot")==0
                && hammer.getString("id").equals("tfc:metal/hammer/copper") && hammer.getInt("count")==1
                && hammer.getCompound("components").getInt("minecraft:damage")==damage,"expected hammer damage "+damage);
    }

    private HomeBuild.Order finished(Territory land,SettlementRoster.Town town,HomePlan plan,int count) throws Exception {
        var parcel=land.at(plan.corner());
        check(parcel!=null && plan.equals(land.home(parcel.id())) && parcel.state()==Territory.State.ACTIVE
                && parcel.cells().size()==plan.layout().size(),"incomplete parcel "+plan);
        var order=land.homeOrder(parcel.id());
        check(order!=null && order.id().equals(parcel.id()) && order.town.equals(town.id()) && order.owner.equals(town.owner())
                && order.core.equals(CORE) && order.supply.trips().isEmpty()
                && order.total==count && order.done()==count && order.complete() && !order.installing
                && town.municipal(order.worker(),order.call.job()),"invalid contract "+plan);
        var occupied=new HashSet<BlockPos>();
        for(var piece:plan.drawing()) {
            var p=piece.pos();
            check(occupied.add(p),"duplicate position "+p);
            expect(p,piece.item(),piece.properties());
            if(p.equals(plan.door()) || piece.item().equals("minecraft:white_bed")) {
                var other=p.equals(plan.door())?p.above():plan.head();
                check(occupied.add(other),"duplicate second half "+other);
                var props=new HashMap<>(piece.properties());
                if (p.equals(plan.door())) props.put("half","upper"); else props.put("part","head");
                expect(other,piece.item(),props);
            }
        }
        check(occupied.size()==count+2,"fixture count");
        for(var cell:plan.layout()) {
            var p=cell.pos();
            check(land.at(p)==parcel,"parcel missing "+p);
            if(!occupied.remove(p)) expect(p,p.getY()<BASE.getY()?"minecraft:stone":"minecraft:air",Map.of());
        }
        check(occupied.isEmpty(),"outside parcel "+occupied);
        return order;
    }

    private static UUID tenant(SettlementRoster.Town town,SettlementPayroll book,Map<UUID,CompoundTag> npcs,
                               ResidentRoutineData routines,HomePlan plan,BlockPos work,boolean loaded) {
        UUID npc=HomeResidence.occupant(town,plan.head());
        check(npc!=null && !town.freeHome(plan.head().asLong()),"empty house "+plan);
        var person=town.residence(npc);
        check(person.work()==work.asLong() && person.workBlock().equals("minecraft:chest")
                && person.profession().equals("builder") && person.form()==SettlementResidency.Form.MUNICIPAL,
                "wrong resident "+person);
        var pay=book.account(npc);
        check(pay!=null && pay.paidTotal()==64 && pay.advance()==64 && pay.advanceDay()==404
                && pay.settledDay()==(loaded?405:404) && pay.advancePending()==!loaded
                && pay.owed()==0 && pay.unpaidTotal()==0 && pay.status()==SettlementPayroll.Status.OPEN,
                "builder advance "+pay);
        var pos=location(npcs,npc,plan.room());
        var observation=routines.observation(npc);
        check(observation!=null && observation.phase().activity()==ResidentRoutinePolicy.Activity.REST
                && observation.phase().day()==pay.settledDay() && observation.core()==CORE.asLong()
                && observation.owner().equals(town.owner()),"evening routine "+observation);
        // HomeYard18 removes the last player and releases chunks after both live ARRIVED checks.
        // Another routine tick may persist an idle status. Still require both entities in their rooms.
        var offset=BlockPos.containing(pos).subtract(plan.door());
        var inward=plan.front().getOpposite();
        int depth=offset.getX()*inward.getStepX()+offset.getZ()*inward.getStepZ();
        boolean expected=switch(observation.state()) {
            case ARRIVED -> Objects.equals(observation.target(),plan.room().asLong());
            case NO_PLAYER,UNLOADED -> observation.target()==null;
            default -> false;
        };
        check(expected && depth>=1 && depth<=3 && offset.getY()==0
                && pos.distanceToSqr(Vec3.atBottomCenterOf(plan.room()))<=2.25,"evening position "+pos+" "+observation);
        System.out.println("PASS "+plan.wood()+" tenant="+npc+" at="+pos+" day="+pay.settledDay()+" paid="+pay.paidTotal()
                +" savedRoutine="+observation.state());
        return npc;
    }

    private record Pair(CompoundTag oak,CompoundTag birch,UUID otherJob,Set<SettlementResidency.Person> residents,
                        long firstPaidRev,long secondPaidRev)
            implements Reading {}

    private Pair pair(Territory land,SettlementJournal journal,SettlementRoster.Town town,boolean loaded) throws Exception {
        var npcs=entities();
        continuity(land,journal,town,npcs,17,loaded?405:404);
        var oak=finished(land,town,OAK,115);
        var birch=finished(land,town,BIRCH,109);
        check(land.homes(town.id(),town.owner()).equals(Map.of(oak.id(),OAK,birch.id(),BIRCH))
                && oak.chest.equals(FIRST) && birch.chest.equals(FIRST)
                && oak.worker().equals(birch.worker()) && oak.call.job().equals(birch.call.job())
                && oak.call.start()<birch.call.start(),"expected one builder on consecutive contracts");
        paths(land,town);
        var box=chest(FIRST);
        var other=chest(SECOND);
        hammer(box,109);
        hammer(other,115);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(birch.save())
                && !other.getCompound("NeoForgeData").contains(HomeBuild.STAMP),"wrong final receipt");
        check(town.homes().equals(Set.of(OLD_HEAD.asLong(),COOK_HEAD.asLong(),OAK.head().asLong(),BIRCH.head().asLong()))
                && town.freeHome(OLD_HEAD.asLong()) && town.residences().size()==3 && town.vacancies().size()==3
                && town.residents().size()==3,"expected three hired residents and a spare bed");
        bed(OLD_HEAD);
        var routines=ResidentRoutineData.load(HomeBookChecks.read(world.resolve("data"),"resident_routines"),null);
        check(!routines.quarantined(),"invalid routines");
        var first=tenant(town,journal.book,npcs,routines,OAK,FIRST,loaded);
        var second=tenant(town,journal.book,npcs,routines,BIRCH,SECOND,loaded);
        check(oak.worker().equals(first) && !second.equals(first),"wrong tenants");
        int till=coins(TILL);
        long paid=journal.book.paidTotal(CORE.asLong());
        check(till==(loaded?64:128) && paid==(loaded?256:192),"physical till="+till+" payroll="+paid);
        System.out.println("PASS D4 pair loaded="+loaded+" houses=2 contracts=115+109 trades=17 till="+till+" paid="+paid);
        return new Pair(oak.save(),birch.save(),town.resident(second).vacancy(),Set.copyOf(town.residences()),
                journal.book.account(first).lastPaidRev(),journal.book.account(second).lastPaidRev());
    }

    void untouched(BlockPos at,HomePlan plan) throws Exception {
        var box=chest(at);
        check(!box.getCompound("NeoForgeData").contains(HomeBuild.STAMP),"second chest claimed");
        var items=new HashMap<String,Integer>();
        var slots=new HashSet<Integer>();
        for (var entry:box.getList("Items",Tag.TAG_COMPOUND)) {
            var stack=(CompoundTag)entry;
            int slot=stack.getByte("Slot"),count=stack.getInt("count");
            check(stack.contains("Slot",Tag.TAG_BYTE) && slot>=0 && slot<27 && slot!=1 && slots.add(slot)
                    && count>0,"invalid spare stock "+stack);
            if (slot==0) check(stack.getString("id").equals("tfc:metal/hammer/copper") && count==1
                    && stack.getCompound("components").getInt("minecraft:damage")==0,"second tool used");
            else items.merge(stack.getString("id"),count,Math::addExact);
        }
        check(slots.contains(0) && items.equals(plan.bill()),"second stock changed "+items);
    }

    /** HomeShift18 signs the non-default bid. Either chest may be the source, depending on the two generated UUIDs. */
    private void shift(Territory land,SettlementJournal journal,SettlementRoster.Town town) throws Exception {
        var plan=new HomePlan(SITE,Direction.NORTH,"oak");
        check(land.yard(CORE)==null && town.owner().equals(OWNER) && Objects.equals(town.treasury(),TILL.asLong())
                && blockEntity(CORE,"frontier:factoria_core").getUUID("Owner").equals(OWNER),"expected fresh shift post");
        var order=finished(land,town,plan,106);
        var original=order.origin;
        var current=order.call;
        check(land.homes(town.id(),OWNER).equals(Map.of(order.id(),plan)) && order.revision==5 && !order.paused
                && original.id().equals(order.id()) && !current.worker().equals(original.worker())
                && !current.job().equals(original.job()) && current.start()-original.start()>=SettlementRoles.get().homeGraceTicks
                && town.municipal(original.worker(),original.job()),"shift identity, grace timer or revision");
        var source=order.chest;
        check(source.equals(WORK) || source.equals(WORK.south(2)),"shift stock address");
        var spare=source.equals(WORK)?WORK.south(2):WORK;
        var box=chest(source);
        hammer(box,106);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(order.save()),"shift receipt");
        untouched(spare,plan);
        var firstHead=BASE.offset(8,0,2);
        var npcs=entities();
        check(town.homes().equals(Set.of(firstHead.asLong(),firstHead.south(2).asLong()))
                && town.vacancies().size()==2 && town.residences().size()==2 && town.residents().size()==2,"shift roster");
        var book=journal.book;
        long core=CORE.asLong();
        check(!book.held(core) && book.paidTotal(core)==192 && book.writtenOff(core)==0 && coins(TILL)==64
                && book.accounts(core).size()==3,"expected three physical advances and 64 remaining");
        var closed=book.accounts(core).stream().filter(a->a.status()==SettlementPayroll.Status.CLOSED).toList();
        check(closed.size()==1 && closed.getFirst().reason()==SettlementPayroll.Reason.NO_HOME,"expected NO_HOME "+closed);
        var gone=closed.getFirst();
        check(town.resident(gone.npc())==null && !npcs.containsKey(gone.npc()),"former worker still present");
        for (var call:List.of(original,current)) {
            var work=call==original?source:spare;
            var head=work.equals(WORK)?firstHead:firstHead.south(2);
            var job=town.vacancy(call.job());
            check(job!=null && job.role().equals("builder") && job.workBlock().equals("minecraft:chest")
                    && job.work()==work.asLong() && job.bed()==head.asLong() && !town.freeHome(job.bed())
                    && town.resident(call.worker()).missingSince()<0,"shift vacancy "+job);
            bed(head);
            var npc=npcs.get(call.worker());
            check(npc!=null,"missing shift worker "+call.worker());
            var home=npc.getCompound("Navigation").getCompound("Home");
            var arrival=new BlockPos(home.getInt("X"),home.getInt("Y"),home.getInt("Z"));
            check(head.distManhattan(arrival)==1 && head.getY()==arrival.getY() && air(arrival)
                    && air(arrival.above()),"wrong arrival point "+arrival);
            var pos=location(npcs,call.worker(),arrival);
            check(land.inside(town.id(),BlockPos.containing(pos)),"worker outside town "+pos);
            var pay=book.account(call.worker());
            check(pay!=null && pay.status()==SettlementPayroll.Status.OPEN && pay.reason()==SettlementPayroll.Reason.NONE
                    && pay.lastPaidRev()==(call==current?3:source.equals(WORK)?1:2),"shift wages "+pay);
        }
        check(gone.lastPaidRev()==(spare.equals(WORK)?1:2),"former worker debit order");
        for (var pay:book.accounts(core)) check(pay.paidTotal()==64 && pay.advance()==64 && pay.advancePending()
                && pay.settledDay()==gone.settledDay() && pay.unpaidTotal()==0 && pay.owed()==0,"shift advance "+pay);
        var receipt=TreasuryReceipts.read(chunk(TILL).getCompound("neoforge:attachments")
                .getCompound("frontier:payroll_receipt"),core);
        check(receipt!=null && receipt.equals(journal.evidence(town).save().getCompound("Proof"))
                && SettlementPayroll.readSnapshot(receipt).equals(book.snapshot(core,OWNER))
                && receipt.getLong("Treasury")==TILL.asLong(),"shift journal and treasury receipt differ");
        var debit=PayrollEvidence.Intent.load(receipt.getCompound("Debit"));
        check(debit.advance() && debit.contract().equals(current.worker()) && debit.vacancy().equals(current.job())
                && debit.due()==64 && debit.tick()<=current.start(),"successor debit "+debit);
        System.out.println("PASS shift done=106 revision=5 paid=192 till=64 order="+order.id()+" source="+source
                +" spare="+spare+" signer="+original.worker()+" NO_HOME="+gone.npc()+" successor="+current.worker());
    }

    private void assignedBed(Map<UUID,CompoundTag> npcs,SettlementRoster.Town town,UUID worker,BlockPos head) throws Exception {
        bed(head);
        assignment(npcs,town,worker,head);
    }

    private void assignment(Map<UUID,CompoundTag> npcs,SettlementRoster.Town town,UUID worker,BlockPos head) throws Exception {
        check(worker.equals(HomeResidence.occupant(town,head)) && !town.freeHome(head.asLong()),"bed assignment "+worker);
        var entity=npcs.get(worker);
        check(entity!=null,"missing NPC "+worker);
        var home=entity.getCompound("Navigation").getCompound("Home");
        var at=new BlockPos(home.getInt("X"),home.getInt("Y"),home.getInt("Z"));
        check(at.getY()==head.getY() && at.distManhattan(head)==1,"invalid old home "+home);
        location(npcs,worker,at);
    }

    private interface Reading {}
    private record Identity(UUID town,UUID parcel,UUID builder,UUID job,SettlementResidency.Contract contract,
                            UUID artisan,SettlementResidency.Contract lease) implements Reading {}

    private Reading verify(String mode) throws Exception {return verify(mode,null);}

    Reading verify(String mode,HomeReloadFaults fault) throws Exception {
        boolean admit=mode.equals("admit") || mode.equals("enlist");
        boolean panes=mode.equals("glass") || admit,restore=mode.equals("restore"),pause=mode.equals("pause") || restore;
        var data=world.resolve("data");
        var raw=HomeBookChecks.read(data,"territory");
        String dim=raw.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"dimension");
        raw.putString("Dimension","offline");
        var roster=HomeBookChecks.read(data,"settlement_roster");
        var payroll=HomeBookChecks.read(data,"settlement_payroll");
        if (fault!=null) fault.inject(this,raw,roster,payroll);
        var land=Territory.load(null,raw);
        check(!land.quarantined(),"territory quarantined");
        var diskRoster=SettlementRoster.decode(roster,dim);
        var diskPayroll=SettlementPayroll.load(payroll,null);
        check(!diskRoster.quarantined(),"roster quarantined");
        check(!diskPayroll.quarantined(),"payroll quarantined");
        var journal=new SettlementJournal(data.resolve("frontier_settlement_journal.dat"),dim,diskRoster,diskPayroll);
        check(!journal.roster.quarantined() && !journal.book.quarantined(),"settlement journal mismatch");
        var town=journal.roster.town(CORE.asLong());
        check(town!=null && journal.consistent(town),"invalid world "+mode);
        check(state(CORE).getString("Name").equals("frontier:factoria_core"),"core block");
        if (mode.equals("consentSite")) {consentSite(land,town);return null;}
        if (mode.equals("consent")) {consent(land,journal,town);return null;}
        if(mode.equals("shift")) {shift(land,journal,town);return null;}
        if(mode.equals("yard")) {
            int value=coins(BlockPos.of(town.treasury()));
            check(value==64 && journal.book.paidTotal(CORE.asLong())==64 && land.yard(CORE)!=null,
                    "original yard cash");
            System.out.println("PASS D4 chunk core + physical treasury="+value);
            yard(land,journal,town);
            return null;
        }
        if (mode.equals("pair") || mode.equals("pairReload")) return pair(land,journal,town,mode.equals("pairReload"));
        var parcel=land.at(SITE);
        var plan=new HomePlan(SITE,Direction.NORTH,"oak",panes);
        check(parcel!=null && plan.equals(land.home(parcel.id())) && parcel.cells().size()==189
                && parcel.state()==(pause?Territory.State.RESERVED:Territory.State.ACTIVE),"wrong title");
        var order=land.homeOrder(parcel.id());
        int done=restore?3:pause?2:106;
        check(order!=null && !order.installing && order.done()==done && order.complete()==!pause
                && order.chest.equals(WORK) && town.treasury()==TILL.asLong(),"order");
        var box=chest(WORK);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(order.save()),"receipt");
        if (restore) {
            check(order.paused && order.revision==3 && order.origin.save().equals(order.call.save())
                    && box.getCompound("NeoForgeData").size()==1 && !order.waiting()
                    && HomeRepair.protectedChest(land,WORK,box.getCompound("NeoForgeData")),"restored receipt");
        } else if (pause) {
            var original=box.getCompound("NeoForgeData");
            HomeAssignment.verifyReceipt(order,original);
            var contents=box.getList("Items",Tag.TAG_COMPOUND).copy();
            for (boolean stale:new boolean[]{false,true}) {
                // In memory only. Keep the same address, inventory, workers and every installed block.
                var replacement=box.copy();
                var dataCopy=replacement.getCompound("NeoForgeData");
                if (stale) dataCopy.getCompound(HomeBuild.STAMP).putInt("Done",1);
                else dataCopy.remove(HomeBuild.STAMP);
                check(contents.equals(replacement.getList("Items",Tag.TAG_COMPOUND)),"changed items");
                try {
                    HomeAssignment.verifyReceipt(order,dataCopy);
                    throw new AssertionError("unverified work chest");
                } catch (IllegalArgumentException | IllegalStateException expected) {
                    check(expected.getMessage().contains(order.chest.toShortString()),"missing original address");
                }
            }
            HomeAssignment.verifyReceipt(order,original);
            System.out.println("PASS in-memory missing and stale receipts blocked, original receipt valid at "+order.chest);
        }
        var drawing=plan.drawing();
        var left=new TreeMap<String,Integer>();
        left.put("minecraft:glass",1); // control in slot 2, ignored by the builder
        for(int i=0;i<drawing.size();i++) {
            var step=drawing.get(i);
            if (i>=done) left.merge(step.item(),1,Integer::sum);
            var block=state(step.pos());
            check(block.getString("Name").equals(i<done?step.item():"minecraft:air"),"block "+i+" "+block);
            if (i<done) for(var prop:step.properties().entrySet())
                check(block.getCompound("Properties").getString(prop.getKey()).equals(prop.getValue()),"state "+i+" "+block);
        }
        if (!pause) {
            var head=state(plan.head());
            var door=state(plan.door().above());
            check(head.getString("Name").equals("minecraft:white_bed") && head.getCompound("Properties").getString("part").equals("head")
                    && door.getString("Name").equals("tfc:wood/door/oak") && door.getCompound("Properties").getString("half").equals("upper"),"fixtures");
        }
        var actual=new TreeMap<String,Integer>();
        boolean tool=false,control=false;
        for (var tag:box.getList("Items",Tag.TAG_COMPOUND)) {
            var s=(CompoundTag)tag;
            int slot=s.getByte("Slot");
            if (slot==0) {
                check(!tool && s.getString("id").equals("tfc:metal/hammer/copper") && s.getInt("count")==1
                        && s.getCompound("components").getInt("minecraft:damage")== (restore?1:panes?106:104),"hammer");
                tool=true;
            } else {
                if (slot==1) control=s.getString("id").equals("minecraft:glass") && s.getInt("count")==1;
                actual.merge(s.getString("id"),s.getInt("count"),Integer::sum);
            }
        }
        check(control && tool==(!pause || restore) && actual.equals(left),"stock "+actual+" expected "+left);
        int till=coins(TILL);
        var pay=journal.book.account(order.worker());
        check(pay.paidTotal()==64 && pay.owed()==0 && till==(admit?128:panes?0:pause?128:64)
                && town.municipal(order.worker(),order.call.job()),"wage or cash");
        var artisan=town.residences().stream().filter(r->r.work()==BASE.offset(11,0,0).asLong()).findFirst().orElse(null);
        check((artisan==null)==(panes && !admit),"artisan");
        var npcs=entities();
        assignedBed(npcs,town,order.worker(),BASE.offset(8,0,2));
        var core=blockEntity(CORE,"frontier:factoria_core");
        check(core.getLong("Turnover")== (panes?8:5) && OWNER.equals(core.getUUID("Owner")),"trades or owner");
        var proof=TreasuryReceipts.read(chunk(TILL).getCompound("neoforge:attachments")
                .getCompound("frontier:payroll_receipt"),CORE.asLong());
        check(proof!=null && proof.equals(journal.evidence(town).save().getCompound("Proof"))
                && proof.getLong("Treasury")==TILL.asLong()
                && journal.book.compatible(CORE.asLong(),SettlementPayroll.readSnapshot(proof)),"cash journal");
        if (admit) {
            bed(plan.head(),plan.front().getOpposite());
            assignment(npcs,town,artisan.npc(),plan.head());
            check(artisan.profession().equals("artisan") && artisan.bed()==plan.head().asLong()
                    && artisan.npc().equals(HomeResidence.occupant(town,plan.head())),"artisan role or bedroom");
            if (mode.equals("enlist")) {
                var work=BlockPos.of(artisan.work());
                check(state(work).getString("Name").equals("minecraft:chest")
                        && chest(work).getList("Items",Tag.TAG_COMPOUND).isEmpty(),"artisan work chest");
            }
            var fresh=journal.book.account(artisan.npc());
            check(town.residents().size()==2 && town.vacancies().size()==2
                    && town.municipal(artisan.npc(),town.resident(artisan.npc()).vacancy())
                    && fresh.status()==SettlementPayroll.Status.OPEN && fresh.paidTotal()==0 && fresh.owed()==0,
                    "new artisan contract or duplicate admission");
            System.out.println("PASS admitted artisan "+artisan.npc()+" on glazed world");
        }
        if (!panes) {
            var old=BASE.offset(8,0,4);
            check(artisan.bed()==(pause?old:plan.head()).asLong(),"resident bed");
            if (pause) assignedBed(npcs,town,artisan.npc(),old);
            else {
                bed(old);
                check(town.freeHome(old.asLong()) && artisan.npc().equals(HomeResidence.occupant(town,plan.head()))
                        && !town.freeHome(plan.head().asLong()),"old bed not released");
                var pos=location(npcs,artisan.npc(),plan.room());
                var offset=BlockPos.containing(pos).subtract(plan.door());
                check(offset.getZ()>=1 && offset.getZ()<=3 && offset.getY()==0
                        && pos.distanceToSqr(Vec3.atBottomCenterOf(plan.room()))<=2.25,"resident outside room "+pos);
                System.out.println("PASS "+mode+" artisan at "+pos+", previous bed available");
            }
        }
        var id=new Identity(town.id(),parcel.id(),order.worker(),order.call.job(),town.residence(order.worker()).contract(),
                panes?null:artisan.npc(),panes?null:artisan.contract());
        System.out.println("PASS "+mode+" done="+done+" till="+till+" materials="+actual+" "+id);
        return id;
    }

    static final BlockPos EXTRA=BASE.offset(23,0,8), PRIVATE_WORK=BASE.offset(20,0,-3), PRIVATE_CASH=BASE.offset(23,0,-3);

    private void consentSite(Territory land,SettlementRoster.Town town) throws Exception {
        for (var p:List.of(EXTRA,EXTRA.east(),PRIVATE_WORK,PRIVATE_CASH)) {
            check(land.inside(town.id(),p) && land.at(p)==null && air(p) && air(p.above())
                    && state(p.below()).getString("Name").equals("minecraft:stone"),"occupied consent fixture "+p);
            for (var plan:List.of(OAK,BIRCH))
                check(plan.layout().stream().noneMatch(cell->cell.pos().equals(p)),"house overlap "+p);
        }
        System.out.println("PASS support, clearance and title for spare bed and two private boxes");
    }

    private void consent(Territory land,SettlementJournal journal,SettlementRoster.Town town) throws Exception {
        check(town.id().equals(D4) && YARD.equals(land.yard(CORE)) && town.privateAccounts.size()==1
                && town.residences().size()==4 && town.vacancies().size()==3,"household count");
        var a=town.privateAccounts.values().iterator().next();
        var p=town.residence(a.npc());
        check(a.available() && a.paid()==0 && a.owed()==0 && a.person().equals(p)
                && p.bed()==OAK.head().asLong() && p.work()==PRIVATE_WORK.asLong()
                && a.cash()==PRIVATE_CASH.asLong() && a.employer().equals(OWNER)
                && !journal.book.used(a.npc()) && !town.freeHome(p.bed()),"private contract or home");
        for (var pos:List.of(PRIVATE_WORK,PRIVATE_CASH)) {
            var data=chest(pos).getCompound("NeoForgeData");
            check(PrivateEmployment.title(town,pos.asLong(),data)
                    && data.getCompound(PrivateEmployment.KEY).getUUID("Contract").equals(a.npc())
                    && chest(pos).getList("Items",Tag.TAG_COMPOUND).isEmpty(),"private chest "+pos);
        }
        var npcs=entities();
        location(npcs,a.npc(),OAK.room());
        for (var job:town.vacancies()) if (job.work()==FIRST.asLong() || job.work()==SECOND.asLong())
            assignedBed(npcs,town,journal.roster.inhabitant(town,job.id()).npc(),
                    job.work()==FIRST.asLong()?OLD_HEAD:EXTRA.east());
        check(land.home(land.at(OAK.head()).id()).equals(OAK) && !town.homes().contains(BIRCH.head().asLong())
                && BIRCH.layout().stream().allMatch(cell->land.at(cell.pos())==null),"wrong plot released");
        bed(BIRCH.head(),BIRCH.front().getOpposite());
        check(journal.book.paidTotal(CORE.asLong())==256 && coins(TILL)==64
                && !chest(FIRST).getCompound("NeoForgeData").contains(HomeBuild.STAMP),"pay or stock stamp");
        hammer(chest(FIRST),109);
        hammer(chest(SECOND),115);
        System.out.println("PASS consent private="+a.npc()+" two municipal returns, private home, boxes, cash, deed");
    }

    private void decree(HomeDiskChecks before) throws Exception {
        var raw=HomeBookChecks.read(world.resolve("data"),"territory");
        String dim=raw.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"release dimension");
        raw.putString("Dimension","offline");
        var land=Territory.load(null,raw);
        var plan=new HomePlan(SITE,Direction.NORTH,"oak");
        var old=before.chest(WORK);
        var order=old.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP);
        var id=order.getUUID("Order");
        check(order.getInt("Done")==2 && land.home(id)==null && land.homeOrder(id)==null,"released signed order");
        for (var cell:plan.layout()) {
            var pos=cell.pos();
            check(land.at(pos)==null && state(pos).equals(before.state(pos)),"changed title or block "+pos);
        }
        var stock=chest(WORK);
        check(!stock.getCompound("NeoForgeData").contains(HomeBuild.STAMP)
                && old.get("Items").equals(stock.get("Items")) && coins(TILL)==128 && coins(TILL)==before.coins(TILL),
                "release stock, stamp or money");
        for (var name:List.of("settlement_roster","settlement_payroll")) {
            var a=HomeBookChecks.read(before.world.resolve("data"),name);
            var b=HomeBookChecks.read(world.resolve("data"),name);
            a.remove("Generation");
            b.remove("Generation");
            check(a.equals(b),"changed "+name);
        }
        var roster=SettlementRoster.decode(HomeBookChecks.read(world.resolve("data"),"settlement_roster"),dim);
        var town=roster.town(CORE.asLong());
        var builder=order.getUUID("Worker");
        var account=SettlementPayroll.load(HomeBookChecks.read(world.resolve("data"),"settlement_payroll"),null).account(builder);
        check(town.municipal(builder,order.getUUID("Job")) && account.paidTotal()==64 && account.owed()==0,"contract");
        assignedBed(entities(),town,builder,BASE.offset(8,0,2));
        System.out.println("PASS decree "+id+" cells="+plan.layout().size()+" stock, blocks, contracts and money retained");
    }

    public static void main(String[] args) throws Exception {
        if (args.length==3 && args[0].equals("decree")) {
            new HomeDiskChecks(Path.of(args[2])).decree(new HomeDiskChecks(Path.of(args[1])));
            return;
        }
        if (args.length==3 && Set.of("admit","enlist").contains(args[0])) {
            var before=new HomeDiskChecks(Path.of(args[1])).verify("glass");
            var after=new HomeDiskChecks(Path.of(args[2])).verify(args[0]);
            check(before.equals(after),"changed town, parcel, builder or builder contract");
            return;
        }
        if (args.length==3 && args[0].equals("restore")) {
            var before=new HomeDiskChecks(Path.of(args[1])).verify("pause");
            var after=new HomeDiskChecks(Path.of(args[2])).verify("restore");
            check(before.equals(after),"changed identity after work chest restoration");
            System.out.println("PASS restored work chest, same assignment and contracts, only third plank and hammer use debited");
            return;
        }
        if(args.length==2 && (Set.of("yard","shift","pause","move","reload","consentSite","consent").contains(args[0]))) {
            new HomeDiskChecks(Path.of(args[1])).verify(args[0]);
            return;
        }
        if (args.length>=2 && (args[0].equals("pair") || args[0].equals("pairReload"))) {
            check(args.length==2 || args.length==3 && args[0].equals("pair"),"pair,world[,reload] or pairReload,world");
            var before=new HomeDiskChecks(Path.of(args[1])).verify(args[0]);
            if (args.length==3) {
                var after=new HomeDiskChecks(Path.of(args[2])).verify("pairReload");
                check(before.equals(after),"changed order, resident, vacancy, contract or debit across restart");
                System.out.println("PASS identical orders, residents, vacancies and contracts across restart");
            }
            return;
        }
        check(args.length==1 || args.length==3,"glass world, or pause move reload worlds");
        var modes=args.length==1?List.of("glass"):List.of("pause","move","reload");
        Reading first=null;
        for(int i=0;i<args.length;i++) {
            var id=new HomeDiskChecks(Path.of(args[i])).verify(modes.get(i));
            if(first!=null) check(first.equals(id),"changed worker, job or contract");
            first=id;
        }
        var faults=System.getProperty("homeFaults");
        if (faults!=null) {
            check(args.length==3,"expected pause,move,reload worlds for fault checks");
            HomeReloadFaults.run(Path.of(faults),Path.of(args[1]),Path.of(args[2]));
        }
    }
}
