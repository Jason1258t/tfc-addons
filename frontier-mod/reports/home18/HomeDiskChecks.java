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
    private final Path world;
    private final Map<Long,CompoundTag> chunks=new HashMap<>();
    private HomeDiskChecks(Path world){this.world=world;}

    static void check(boolean ok,String message) {if(!ok) throw new AssertionError(message);}

    private CompoundTag chunk(BlockPos p) throws Exception {
        int x=p.getX()>>4,z=p.getZ()>>4;
        long key=BlockPos.asLong(x,0,z);
        if (chunks.containsKey(key)) return chunks.get(key);
        var path=world.resolve("region/r."+(x>>5)+"."+(z>>5)+".mca");
        try (var file=new RandomAccessFile(path.toFile(),"r")) {
            file.seek(4L*((x&31)+32*(z&31)));
            int loc=file.readInt();
            check((loc>>>8)>=2,"missing chunk "+x+" "+z);
            file.seek((loc>>>8)*4096L);
            int length=file.readInt()-1;
            check(length>0 && length<=(loc&255)*4096-5 && file.readByte()==2,"expected inline zlib");
            var bytes=new byte[length];
            file.readFully(bytes);
            try(var in=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes)))) {
                var chunk=NbtIo.read(in,NbtAccounter.create(32L<<20));
                check(chunk.getInt("xPos")==x && chunk.getInt("zPos")==z,"shifted chunk");
                chunks.put(key,chunk);
                return chunk;
            }
        }
    }

    private CompoundTag state(BlockPos p) throws Exception {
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

    private CompoundTag blockEntity(BlockPos p,String id) throws Exception {
        check(state(p).getString("Name").equals(id),"block "+p+" "+id);
        for (var elem:chunk(p).getList("block_entities",Tag.TAG_COMPOUND)) {
            var t=(CompoundTag)elem;
            if(t.getInt("x")==p.getX() && t.getInt("y")==p.getY() && t.getInt("z")==p.getZ()
                    && t.getString("id").equals(id)) return t;
        }
        throw new AssertionError("missing "+id+" "+p);
    }

    private CompoundTag chest(BlockPos p) throws Exception {
        return blockEntity(p,"minecraft:chest");
    }

    private int coins(BlockPos p) throws Exception {
        int value=0;
        for(var tag:chest(p).getList("Items",Tag.TAG_COMPOUND)) {
            var s=(CompoundTag)tag;
            int k=PayrollPlan.denomination(s.getString("id"));
            check(k>=0 && s.getInt("count")>0,"not money "+s);
            value=Math.addExact(value,Math.toIntExact(PayrollPlan.VALUES[k]*s.getInt("count")));
        }
        return value;
    }

    private boolean air(BlockPos p) throws Exception { return state(p).getString("Name").equals("minecraft:air"); }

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
        var core=blockEntity(CORE,"frontier:factoria_core");
        check(core.getLong("Turnover")==2 && core.getUUID("Owner").equals(town.owner()),"D4 turnover "+core.getLong("Turnover"));
        var yard=land.parcel(land.yard(CORE));
        var all=new HashSet<BlockPos>();
        check(yard.cells().size()==1521 && yard.state()==Territory.State.ACTIVE && yard.town().equals(town.id())
                && yard.owner().equals(town.owner()),"D4 yard");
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

    private record Identity(UUID town,UUID parcel,UUID builder,UUID job,SettlementResidency.Contract contract,
                            UUID artisan,SettlementResidency.Contract lease) {}

    private Identity verify(String mode) throws Exception {
        boolean panes=mode.equals("glass"),pause=mode.equals("pause");
        var data=world.resolve("data");
        var raw=HomeBookChecks.read(data,"territory");
        String dim=raw.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"dimension");
        raw.putString("Dimension","offline");
        var land=Territory.load(null,raw);
        var journal=new SettlementJournal(data.resolve("frontier_settlement_journal.dat"),dim,
                SettlementRoster.decode(HomeBookChecks.read(data,"settlement_roster"),dim),
                SettlementPayroll.load(HomeBookChecks.read(data,"settlement_payroll"),null));
        var town=journal.roster.town(CORE.asLong());
        check(!land.quarantined() && town!=null && journal.consistent(town),"invalid world "+mode);
        check(state(CORE).getString("Name").equals("frontier:factoria_core"),"core block");
        if(mode.equals("yard")) {
            int value=coins(BlockPos.of(town.treasury()));
            check(value==64 && land.yard(CORE)!=null,"original yard cash");
            System.out.println("PASS D4 chunk core + physical treasury="+value);
            yard(land,journal,town);
            return null;
        }
        var parcel=land.at(SITE);
        var plan=new HomePlan(SITE,Direction.NORTH,"oak",panes);
        check(parcel!=null && plan.equals(land.home(parcel.id())) && parcel.cells().size()==189
                && parcel.state()==(pause?Territory.State.RESERVED:Territory.State.ACTIVE),"wrong title");
        var order=land.homeOrder(parcel.id());
        int done=pause?2:106;
        check(order!=null && !order.installing && order.done()==done && order.complete()==!pause
                && order.chest.equals(WORK) && town.treasury()==TILL.asLong(),"order");
        var box=chest(WORK);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(order.save()),"receipt");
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
                        && s.getCompound("components").getInt("minecraft:damage")== (panes?106:104),"hammer");
                tool=true;
            } else {
                if (slot==1) control=s.getString("id").equals("minecraft:glass") && s.getInt("count")==1;
                actual.merge(s.getString("id"),s.getInt("count"),Integer::sum);
            }
        }
        check(control && tool!=pause && actual.equals(left),"stock "+actual+" expected "+left);
        int till=coins(TILL);
        var pay=journal.book.account(order.worker());
        check(pay.paidTotal()==64 && pay.owed()==0 && till==(panes?0:pause?128:64)
                && town.municipal(order.worker(),order.call.job()),"wage or cash");
        var artisan=town.residences().stream().filter(r->r.work()==BASE.offset(11,0,0).asLong()).findFirst().orElse(null);
        check((artisan==null)==panes,"artisan");
        if (!panes) check(artisan.bed()==(pause?BASE.offset(8,0,4):plan.head()).asLong(),"resident bed");
        var id=new Identity(town.id(),parcel.id(),order.worker(),order.call.job(),town.residence(order.worker()).contract(),
                panes?null:artisan.npc(),panes?null:artisan.contract());
        System.out.println("PASS "+mode+" done="+done+" till="+till+" materials="+actual+" "+id);
        return id;
    }

    public static void main(String[] args) throws Exception {
        if(args.length==2 && args[0].equals("yard")) {new HomeDiskChecks(Path.of(args[1])).verify("yard");return;}
        check(args.length==1 || args.length==3,"glass world, or pause move reload worlds");
        var modes=args.length==1?List.of("glass"):List.of("pause","move","reload");
        Identity first=null;
        for(int i=0;i<args.length;i++) {
            var id=new HomeDiskChecks(Path.of(args[i])).verify(modes.get(i));
            if(first!=null) check(first.equals(id),"changed worker, job or contract");
            first=id;
        }
    }
}
