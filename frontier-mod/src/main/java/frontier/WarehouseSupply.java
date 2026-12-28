package frontier;

import frontier.SettlementService.Context;
import frontier.WarehouseCertificate.Bin;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;

import static frontier.Territory.require;

/** The map holds the permission, the block holds only its identity. A copied address is not a grant. */
final class WarehouseSupply {
    static final String KEY="FrontierWarehouseBin";
    private WarehouseSupply() {}

    record Offer(UUID parcel,WarehouseCertificate seen,long signature,long expires,List<WeakReference<ChestBlockEntity>> boxes) {
        boolean matches(LandBook.Request request,WarehouseCertificate current,long now) {
            int i=request.choice();
            return current!=null && seen==current && now<expires && signature!=0 && request.revision()==signature
                    && parcel.equals(request.id()) && i>=0 && i<2 && current.bins().get(i).equals(request.first())
                    && request.last().equals(request.first())
                    && request.action()==(enabled(current.bin(i))?LandBook.Action.DISCONNECT_BIN:LandBook.Action.CONNECT_BIN);
        }
    }

    static WarehouseCertificate at(ServerLevel level,BlockPos pos) {
        var land=Territory.get(level);
        var p=land.at(pos);
        return p==null ? null : land.certificate(p.id());
    }

    static boolean enabled(Bin b) { return b!=null && b.enabled(); }

    static boolean matches(Bin b,CompoundTag data) {
        return b!=null && data.hasUUID(KEY) && b.seal().equals(data.getUUID(KEY));
    }

    static boolean accepts(WarehouseCertificate cert,BlockPos pos,CompoundTag data) {
        int i=cert.bins().indexOf(pos);
        return i>=0 && enabled(cert.bin(i)) && matches(cert.bin(i),data);
    }

    private static void stamp(ChestBlockEntity chest,UUID seal) {
        chest.getPersistentData().putUUID(KEY,seal);
        chest.setChanged();
    }

    /** Called only after inspection of both empty, unmarked chests, in the same server turn. */
    static WarehouseCertificate identify(ServerLevel level,WarehouseCertificate c) {
        var bins=c.bins();
        var boxes=new ArrayList<ChestBlockEntity>();
        for (var p:bins) {
            require(level.hasChunkAt(p) && level.getBlockEntity(p) instanceof ChestBlockEntity,"Сундук исчез при приёмке");
            var chest=(ChestBlockEntity)level.getBlockEntity(p);
            require(YardLand.unassigned(level,chest,false),"Изменился сундук при приёмке");
            boxes.add(chest);
        }
        var result=new WarehouseCertificate(c.corner(),c.front(),c.wood(),c.inspector(),c.vacancy(),
                new Bin(UUID.randomUUID(),false),new Bin(UUID.randomUUID(),false));
        for (int i=0;i<2;i++) stamp(boxes.get(i),result.bin(i).seal());
        return result;
    }

    static String block(WarehouseCertificate c) { return "tfc:wood/chest/"+c.wood(); }

    /** Inspect neither item stacks nor neighbour inventories. Only a fresh empty replacement can be enrolled. */
    private static ChestBlockEntity physical(ServerPlayer owner,Territory.Parcel p,WarehouseCertificate cert,BlockPos pos) {
        var l=owner.serverLevel();
        require(p.owner().equals(owner.getUUID()) && cert.bins().contains(pos)
                && l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null
                && l.getWorldBorder().isWithinBounds(pos) && l.mayInteract(owner,pos)
                && CourierAccess.permitted(l,owner,new BlockPos[]{pos.below(),pos,pos.above()}),
                "Проверьте доступ и загрузку склада");
        var state=l.getBlockState(pos);
        require(state.getBlock() instanceof ChestBlock && BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(block(cert))
                && state.getValue(ChestBlock.TYPE)==ChestType.SINGLE && state.getValue(ChestBlock.FACING)==cert.front()
                && state.getFluidState().isEmpty() && l.getBlockEntity(pos) instanceof ChestBlockEntity,
                "Нужен одиночный сундук по чертежу");
        var chest=(ChestBlockEntity)l.getBlockEntity(pos);
        require(!chest.isRemoved() && chest.getLootTable()==null && !chest.collectComponents().has(DataComponents.LOCK)
                && !chest.hasCustomName() && chest.canOpen(owner) && !ChestBlock.isChestBlockedAt(l,pos),
                "Проверьте крышку, имя и замок сундука");
        var data=chest.getPersistentData();
        require(data.getAllKeys().stream().allMatch(k->k.equals(KEY) || k.equals(CourierOrder.KEY)),
                "Сундук занят другим хозяйством");
        TerritoryGuard.site(owner,p.town(),pos,false);
        return chest;
    }

    static ChestBlockEntity connected(ServerPlayer owner,UUID town,BlockPos pos) {
        var land=Territory.get(owner.serverLevel());
        var p=land.at(pos);
        require(p!=null && p.town().equals(town) && p.owner().equals(owner.getUUID()),"Чужой участок");
        var cert=land.certificate(p.id());
        require(cert!=null,"Проверьте акт приёмки");
        var chest=physical(owner,p,cert,pos);
        require(accepts(cert,pos,chest.getPersistentData()),"Сундук не подключён к снабжению");
        return chest;
    }

    private static ChestBlockEntity candidate(Context c,Territory.Parcel p,WarehouseCertificate cert,int i) {
        var pos=cert.bins().get(i);
        var chest=physical(c.actor(),p,cert,pos);
        if (!matches(cert.bin(i),chest.getPersistentData()))
            require(YardLand.unassigned(c.level(),chest,false),"Для замены нужен пустой сундук без меток");
        return chest;
    }

    private static void available(Context c,BlockPos pos) {
        require(!CourierJob.book(c.level()).occupied(pos),"Завершите доставку или возврат груза");
    }

    static void review(Context c,Territory.Parcel p,WarehouseCertificate cert,CompoundTag out) {
        var actor=c.actor();
        require(actor.containerMenu instanceof FactoriaCoreMenu && p.owner().equals(actor.getUUID())
                && p.town().equals(c.town().id()),"Откройте книгу своего склада");
        var menu=(FactoriaCoreMenu)actor.containerMenu;
        require(menu.stillValid(actor) && menu.corePos().asLong()==c.town().core(),"Снова откройте книгу");
        var supply=new CompoundTag();
        supply.putUUID("Parcel",p.id());
        var rows=new ListTag();
        var refs=new ArrayList<WeakReference<ChestBlockEntity>>();
        for (int i=0;i<2;i++) {
            var pos=cert.bins().get(i);
            boolean on=enabled(cert.bin(i));
            var row=new CompoundTag();
            row.putLong("Pos",pos.asLong());
            row.putBoolean("Enabled",on);
            ChestBlockEntity chest=null;
            try {
                available(c,pos);
                // Revocation only touches this owner's ledger, even if a chest vanished or is locked.
                if (on) row.putBoolean("CanChange",true);
                chest=on?connected(actor,p.town(),pos):candidate(c,p,cert,i);
                row.putBoolean("CanChange",true);
                row.putString("Reason",on?"Доступен кладовщику":matches(cert.bin(i),chest.getPersistentData())
                        ?"Не участвует в снабжении":"Новый пустой сундук");
            } catch (IllegalStateException|IllegalArgumentException ex) {
                row.putString("Reason",String.valueOf(ex.getMessage()));
            }
            refs.add(new WeakReference<>(chest));
            rows.add(row);
        }
        long signature=UUID.randomUUID().getLeastSignificantBits();
        menu.supplyOffer=new Offer(p.id(),cert,signature,c.level().getGameTime()+1200,List.copyOf(refs));
        supply.putLong("Signature",signature);
        supply.put("Bins",rows);
        out.put("Supply",supply);
    }

    static String apply(Context c,LandBook.Request q,CompoundTag out) {
        var actor=c.actor();
        require(actor.containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)actor.containerMenu;
        var offer=menu.supplyOffer;
        menu.supplyOffer=null;
        var land=Territory.get(c.level());
        var cert=land.certificate(q.id());
        require(menu.containerId==q.menu() && menu.corePos().asLong()==c.town().core() && menu.stillValid(actor)
                && offer!=null && offer.matches(q,cert,c.level().getGameTime()),"Повторите осмотр склада");
        var p=land.parcel(q.id());
        require(p.owner().equals(actor.getUUID()) && p.town().equals(c.town().id()),"Чужой склад");
        available(c,q.first());
        int index=q.choice();
        boolean enable=q.action()==LandBook.Action.CONNECT_BIN;
        var bin=cert.bin(index);
        if (enable) {
            var chest=candidate(c,p,cert,index);
            require(offer.boxes().get(index).get()==chest,"Сундук изменился. Повторите осмотр");
            boolean known=matches(bin,chest.getPersistentData());
            var seal=known?bin.seal():UUID.randomUUID();
            land.changeBin(p.town(),p.owner(),p.id(),cert,index,seal,true);
            if (!known) stamp(chest,seal);
        } else land.changeBin(p.town(),p.owner(),p.id(),cert,index,bin.seal(),false);
        review(c,p,land.certificate(p.id()),out);
        return enable?"Сундук подключён к снабжению":"Сундук отключён. Вещи остались на месте";
    }
}
