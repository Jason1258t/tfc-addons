package frontier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import static frontier.CourierChecks.*;
import static frontier.LandBook.Action.*;

public final class BinChecks {
    static int checks;
    static void test(boolean ok) {
        if (!ok) throw new AssertionError("T13 #"+checks);
        checks++;
    }
    static void refuse(Runnable op) {
        try { op.run(); } catch (IllegalStateException|IllegalArgumentException ex) {checks++;return;}
        throw new AssertionError("Missing refusal "+checks);
    }
    static CompoundTag stamp(UUID seal) {
        var tag=new CompoundTag();
        tag.putUUID(WarehouseSupply.KEY,seal);
        return tag;
    }
    static void permissions() {
        var corner=new BlockPos(25,70,7);
        var face=Direction.NORTH;
        var samples=WarehousePlan.layout(corner,face).stream().map(p->{
            var t=new CompoundTag();
            t.putString("Name",p.pos().getY()<corner.getY()?"minecraft:stone":"minecraft:air");
            return t;
        }).toList();
        var land=new Territory(null);
        land.found(TOWN,corner.offset(-5,0,-5),corner.offset(10,0,10));
        var parcel=land.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(corner,face,samples));
        land.signWarehouse(TOWN,OWNER,parcel,"oak",samples);
        var call=new WarehouseVisit.Call(parcel,WORKER,VACANCY,101);
        land.dispatch(call);
        land.touched(corner);
        land.acceptWarehouse(TOWN,OWNER,call,"oak",new WarehouseBuildInspection.Report(39,0,0,0,174,List.of()));
        var legacy=land.save(new CompoundTag(),null);
        var ledger=Territory.load(null,legacy.copy());
        var cert=ledger.certificate(parcel);
        var a=cert.bins().getFirst(); var b=cert.bins().getLast();
        var x=id(11); var y=id(12);
        test(cert.first()==null && cert.second()==null && !WarehouseSupply.accepts(cert,a,stamp(x)));
        var offer=new WarehouseSupply.Offer(parcel,cert,101,500,List.of());
        var q=new LandBook.Request(1,CONNECT_BIN,corner,a,a,parcel,101,0);
        test(offer.matches(q,cert,499));
        test(!offer.matches(q,cert,500));
        var ready=new DeliveryBook.Dispatch(B,null,null,null,6,null,null);
        var send=new LandBook.Request(1,DELIVERY_SEND,corner,DEST,DEST,parcel,75,4);
        var form=new DeliveryBook.Offer(parcel,cert,499,Map.of(75L,ready));
        test(form.choose(send,cert,498)==ready);
        refuse(()->form.choose(send,cert,499));
        refuse(()->form.choose(send,cert.update(0,x,true),498));
        for (var bad:List.of(
                new LandBook.Request(1,DELIVERY_SEND,corner,DEST,DEST,parcel,75,0),
                new LandBook.Request(1,DELIVERY_SEND,corner,DEST,DEST,parcel,75,7),
                new LandBook.Request(1,DELIVERY_SEND,corner,DEST,DEST,parcel,76,1),
                new LandBook.Request(1,DELIVERY_SEND,corner,DEST,WORK,parcel,75,1),
                new LandBook.Request(1,DELIVERY_SEND,corner,WORK,WORK,parcel,75,1),
                new LandBook.Request(1,DELIVERY_CANCEL,corner,DEST,DEST,parcel,75,0)))
            refuse(()->form.choose(bad,cert,498));
        for (var phase:CourierJob.Phase.values()) {
            var stop=new DeliveryBook.Dispatch(B,null,null,null,0,ORDER,phase);
            test(!stop.matches(send));
            test(stop.matches(new LandBook.Request(1,DELIVERY_CANCEL,corner,DEST,DEST,parcel,75,0))
                    == (phase==CourierJob.Phase.RESERVED || phase==CourierJob.Phase.CARRYING));
        }
        test(!offer.matches(q,Territory.load(null,legacy).certificate(parcel),499));
        for (var bad:List.of(
                new LandBook.Request(1,CONNECT_BIN,corner,b,b,parcel,101,0),
                new LandBook.Request(1,CONNECT_BIN,corner,a,b,parcel,101,0),
                new LandBook.Request(1,CONNECT_BIN,corner,a,a,parcel,102,0),
                new LandBook.Request(1,CONNECT_BIN,corner,a,a,OTHER,101,0),
                new LandBook.Request(1,CONNECT_BIN,corner,a,a,parcel,101,2),
                new LandBook.Request(1,DISCONNECT_BIN,corner,a,a,parcel,101,0)))
            test(!offer.matches(bad,cert,499));
        refuse(()->ledger.changeBin(TOWN,OTHER,parcel,cert,0,x,true));
        refuse(()->ledger.changeBin(OTHER,OWNER,parcel,cert,0,x,true));
        ledger.changeBin(TOWN,OWNER,parcel,cert,0,x,true);
        var current=ledger.certificate(parcel);
        test(!offer.matches(q,current,499));
        test(WarehouseSupply.accepts(current,a,stamp(x)) && !WarehouseSupply.accepts(current,b,stamp(x)));
        test(!WarehouseSupply.accepts(current,a,stamp(y)) && !WarehouseSupply.accepts(current,a,new CompoundTag()));
        refuse(()->ledger.changeBin(TOWN,OWNER,parcel,cert,1,y,true));
        refuse(()->ledger.changeBin(TOWN,OWNER,parcel,current,1,x,true));
        refuse(()->ledger.changeBin(TOWN,OWNER,parcel,current,0,y,false));
        ledger.changeBin(TOWN,OWNER,parcel,current,1,y,true);
        ledger.changeBin(TOWN,OWNER,parcel,ledger.certificate(parcel),0,x,false);
        var saved=ledger.save(new CompoundTag(),null);
        var restored=Territory.load(null,saved.copy());
        var after=restored.certificate(parcel);
        test(!WarehouseSupply.accepts(after,a,stamp(x)) && WarehouseSupply.accepts(after,b,stamp(y)));
        test(after.first().seal().equals(x) && !WarehouseSupply.accepts(after,b,stamp(x)));
        test(saved.equals(restored.save(new CompoundTag(),null)));
        var first=saved.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).getCompound("Canopy").getCompound("First");
        first.putInt("Enabled",1);
        var corrupt=Territory.load(null,saved.copy());
        test(corrupt.quarantined() && corrupt.save(new CompoundTag(),null).equals(saved));
    }
    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        permissions();
        var f=new Scene();
        test(!f.book.occupied(WORK));
        f.reserve(); f.reload();
        test(f.book.inbound(TOWN,OWNER,DEST)==f.o() && f.book.inbound(TOWN,OTHER,DEST)==null
                && f.book.inbound(OTHER,OWNER,DEST)==null && f.book.inbound(TOWN,OWNER,WORK)==null);
        test(f.book.occupied(WORK) && f.book.occupied(DEST));
        f.visit(WORK); f.reload();
        test(f.book.occupied(WORK) && f.book.occupied(DEST));
        f.visit(DEST); f.reload();
        test(!f.book.occupied(WORK) && !f.book.occupied(DEST));
        test(f.book.inbound(TOWN,OWNER,DEST).phase()==CourierJob.Phase.DONE);
        var lost=new Scene();
        lost.reserve(); lost.visit(WORK);
        test(!lost.o().confirmed(lost.source,null));
        lost.book.cancelOwned(OWNER,ORDER);
        test(lost.o().confirmed(lost.source,null));
        var copied=read(WORK,save(lost.source));
        test(!lost.o().confirmed(copied,null));
        var restarted=CourierJob.load(lost.image(),lookup).owned(OWNER,ORDER);
        test(!restarted.confirmed(lost.source,null));
        lost.book.visit(lost.o(),lost.source,null,WORK);
        lost.counts(6,0,0);
        test(!lost.o().canReturnDirectly() && lost.o().phase()==CourierJob.Phase.CANCELLED);
        var restricted=new SimpleContainer(18) {
            @Override public boolean canPlaceItem(int slot,ItemStack stack) {return slot==17;}
        };
        test(CourierOrder.space(restricted,false,goods(4),lookup)==17);
        test(CourierOrder.space(restricted,true,goods(4),lookup)==-1);
        restricted.setItem(17,goods(63));
        test(CourierOrder.space(restricted,false,goods(4),lookup)==-1);
        test(LandSurvey.hint(Blocks.CHEST.defaultBlockState())==LandSurvey.Use.STORAGE);
        test(LandSurvey.hint(Blocks.ENDER_CHEST.defaultBlockState())==LandSurvey.Use.PRIVATE);
        test(StorageSurvey.describe(Blocks.STONE.defaultBlockState()).isEmpty());
        System.out.println("T13 MODEL PASS checks="+checks+" legacy=off signature=once swapped=blocked second=on busy=both");
    }
}
