package frontier;

import java.io.DataInputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.InflaterInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import static frontier.TradeChecks.*;
import static frontier.FarmMarket.Action.BUY;
import static frontier.FarmMarket.Action.RESERVE;
import static frontier.FarmMarket.Action.CANCEL;
import static frontier.FreeFarmCounter.Turn.*;

/** Read the failed HARVEST18 world. Only a disposable copy of the account may be modified. */
final class FarmClosingChecks {
    private static CompoundTag chunk(Path path,int x,int z) throws Exception {
        try (var in=new RandomAccessFile(path.toFile(),"r")) {
            in.seek(4L*(x%32+32*(z%32)));
            int header=in.readInt();
            in.seek((header>>>8)*4096L);
            int size=in.readInt()-1;
            test(size>0 && size<=(header&255)*4096-5 && in.readByte()==2);
            var bytes=new byte[size];
            in.readFully(bytes);
            try (var compressed=new DataInputStream(new InflaterInputStream(new java.io.ByteArrayInputStream(bytes)))) {
                return NbtIo.read(compressed,NbtAccounter.create(8<<20));
            }
        }
    }

    private static FarmStore.Port port(CompoundTag region,BlockPos pos) {
        for (var entry:region.getList("block_entities",Tag.TAG_COMPOUND)) {
            var n=(CompoundTag)entry;
            if (n.getInt("x")!=pos.getX() || n.getInt("y")!=pos.getY() || n.getInt("z")!=pos.getZ()) continue;
            var chest=chest(pos);
            for (var t:n.getList("Items",Tag.TAG_COMPOUND)) {
                var item=(CompoundTag)t;
                if ("numismatics:spur".equals(item.getString("id")))
                    chest.setItem(item.getByte("Slot"),ItemStack.parse(lookup,item).orElseThrow());
            }
            return new FarmStore.Port(chest,n.getCompound("NeoForgeData").copy(),chest::setChanged);
        }
        throw new AssertionError("chest "+pos);
    }

    public static void main(String[] args) throws Exception {
        bootstrap();
        boolean pair=args.length>2 && args[2].equals("pair");
        var world=Path.of(args[0],pair?"20261229-144640-7dd9/world":"20261229-125525-326b/world");
        Path file;
        try (var files=Files.list(world.resolve("data"))) {
            var ledgers=files.filter(p->p.getFileName().toString().startsWith("frontier_farm_")).toList();
            test(ledgers.size()==1);
            file=ledgers.getFirst();
        }
        var original=Files.readAllBytes(file);
        var dir=Files.createDirectories(Path.of(args[1]));
        var copy=Files.write(dir.resolve("f2.dat"),original);
        var root=history(dir);
        var farmer=root.getUUID("Owner");
        var market=new FarmStore(copy,"minecraft:overworld",farmer,lookup,Restaurant::denomination);
        var work=market.work();
        var city=new BlockPos(1612,200,1611);
        var region=chunk(world.resolve("region/r.3.3.mca"),100,100);
        var source=port(region,work);
        var till=port(region,city);
        var pos=chunk(world.resolve("entities/r.3.3.mca"),100,100).getList("Entities",10).stream()
                .map(CompoundTag.class::cast).filter(e->farmer.equals(e.getUUID("UUID"))).findFirst().orElseThrow().getList("Pos",6);
        double distance=new Vec3(pos.getDouble(0),pos.getDouble(1),pos.getDouble(2)).distanceToSqr(Vec3.atCenterOf(work));
        long tick=NbtIo.readCompressed(world.resolve("level.dat"),NbtAccounter.create(16<<20)).getCompound("Data").getLong("Time");
        long period=tick/24000;
        var rows=market.rows(source);
        if (pair) {
            test(rows.size()==2 && period==0 && distance>36);
            for (var v:rows) test(v.balance()==9 && v.period()==period && v.reserved()==0 && v.free()==3);
            test(FreeFarmCounter.away(distance) && FreeFarmCounter.turn(rows,period,distance)==WAIT);
            test(FreeFarmCounter.away(Double.NaN));
            test(!FreeFarmCounter.away(36) && FreeFarmCounter.away(36.0001)
                    && FreeFarmCounter.turn(rows,period,36)==TRADE);
            test(root.getList("History",10).size()==6 && Arrays.equals(Files.readAllBytes(file),original));
            for (var action:FarmMarket.Action.values()) {
                test(FarmMarket.sellerAllowed(action,36,false,false));
                test(!FarmMarket.sellerAllowed(action,distance,false,false));
                test(FarmMarket.sellerAllowed(action,distance,true,false)==(action==BUY));
                test(FarmMarket.sellerAllowed(action,distance,false,true)==(action==RESERVE || action==CANCEL || action==BUY));
                test(!FarmMarket.sellerAllowed(action,Double.NaN,false,true));
            }
            var owner=root.getUUID("Town");
            var rate=rows.getFirst().rateBps();
            var site=new FarmAccess.Site(owner,null,work,city,period,rate,FreeFarmCounter.TERMS);
            var active=KitchenTrade.active(farmer,site,rows,false,lookup);
            var page=KitchenOrderBook.list(active);
            test(page.size()==2 && page.getCompound(0).getInt("Available")==3 && page.getCompound(1).getInt("Available")==3);
            var row=KitchenOrderBook.select(active,active.getFirst().lot(),1);
            var q=KitchenTrade.choose(active,row.lot(),1);
            var w=KitchenTrade.create(id(240),kitchen,q);
            var env=new FarmStore.Environment(owner,work,source,city,till,w.actor(),w.port(),period,rate,FreeFarmCounter.TERMS);
            test(market.execute(env,w.request(RESERVE)).status().equals("OK"));
            test(KitchenTrade.active(farmer,site,market.views(source),true,lookup).equals(List.of(q)));
            test(market.execute(env,w.request(CANCEL)).status().equals("OK"));
            test(KitchenTrade.active(farmer,site,market.views(source),false,lookup).equals(active));
            var paid=KitchenTrade.create(id(241),kitchen,q);
            var e=new FarmStore.Environment(owner,work,source,city,till,paid.actor(),paid.port(),period,rate,FreeFarmCounter.TERMS);
            test(market.execute(e,paid.request(RESERVE)).status().equals("OK"));
            paid.port().container().setItem(0,new ItemStack(coin,3));
            test(market.execute(e,paid.request(BUY)).status().equals("OK"));
            var loaded=new FarmStore(copy,"minecraft:overworld",farmer,lookup,Restaurant::denomination);
            test(loaded.execute(e,paid.request(BUY)).status().equals("REPLAY"));
            var after=loaded.views(source);
            test(after.size()==2 && after.stream().allMatch(v->v.balance()==12 && v.reserved()==0
                    && v.free()==(v.lot().equals(q.lot())?2:3)));
            test(paid.port().container().countItem(coin)==0 && paid.port().container().countItem(rows.getFirst().stock().getItem())==1);
            test(Arrays.equals(Files.readAllBytes(file),original));
            System.out.println("PASS PAIR18 failed-save distance="+Math.sqrt(distance)
                    +" absent=true lots=3+3 balance=9 copy=2+3 paid=3 replay=stable checks="+checks);
            return;
        }
        var old=rows.getFirst();
        test(old.period()==1 && period==2 && old.balance()==12 && old.reserved()==0 && old.free()==2 && distance>36);
        test(till.container().countItem(coin)==64 && root.getList("History",10).size()==3);
        test(FreeFarmCounter.turn(rows,period,distance)==APPROACH);
        test(FreeFarmCounter.turn(rows,period,36.0001)==APPROACH && FreeFarmCounter.turn(rows,period,36)==CLOSE);
        test(FreeFarmCounter.turn(rows,1,distance)==WAIT && FreeFarmCounter.turn(rows,1,1)==TRADE);
        test(FreeFarmCounter.turn(List.of(),period,distance)==WAIT);

        var attempts=new FarmClosingWalk.Attempts();
        int n=0;
        for (long at=48000;at<72000;at++) if (attempts.request(at)) {
            test(at==48000 || at==48100 || at==49300);
            n++;
        }
        test(n==3 && attempts.request(72000));
        var env=new FarmStore.Environment(root.getUUID("Town"),work,source,city,till,null,null,period,1000,FreeFarmCounter.TERMS);
        var close=new FarmMarket.Request(old.closeId(),farmer,FarmMarket.Action.CLOSE,null,0,0,-1);
        // Here the farmer is assumed to have returned. Actual movement is a stand-only observation.
        test(market.execute(env,close).status().equals("OK"));
        var reload=new FarmStore(copy,"minecraft:overworld",farmer,lookup,Restaurant::denomination);
        test(reload.execute(env,close).status().equals("REPLAY"));
        var after=reload.view(source);
        test(after.balance()==11 && after.period()==2 && after.carryBps()==2000 && after.revenue()==0
                && after.closeAttempt()==old.closeAttempt()+1 && till.container().countItem(coin)==65);
        test(FreeFarmCounter.turn(reload.rows(source),period,distance)==WAIT);
        test(history(dir).getList("History",10).size()==4 && Arrays.equals(Files.readAllBytes(file),original));
        System.out.println("PASS HARVEST18 failed-save distance="+Math.sqrt(distance)
                +" due=APPROACH searches="+n+" tax=1 farm=11 town=65 carry=2000 replay=stable checks="+checks);
    }
}
