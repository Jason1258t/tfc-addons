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

/** Read-only, stopped stand worlds only. Reject unavailable chunks and unsupported region encodings. */
final class HomeDiskChecks {
    static final BlockPos BASE=new BlockPos(1600,200,1600), CORE=BASE.offset(6,1,11),
            WORK=BASE.offset(12,0,3), TILL=BASE.offset(2,0,4), SITE=BASE.offset(15,0,3);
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

    private CompoundTag chest(BlockPos p) throws Exception {
        check(state(p).getString("Name").equals("minecraft:chest"),"chest block "+p);
        for (var elem:chunk(p).getList("block_entities",Tag.TAG_COMPOUND)) {
            var t=(CompoundTag)elem;
            if(t.getInt("x")==p.getX() && t.getInt("y")==p.getY() && t.getInt("z")==p.getZ()
                    && t.getString("id").equals("minecraft:chest")) return t;
        }
        throw new AssertionError("missing chest "+p);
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
