package frontier;

import frontier.SettlementService.Context;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.Territory.require;

/** Exact unmodified spur and plain supplies only. The escrow and earnings are in the survey ledger. */
final class SurveyFunds {
    private static final String DEBIT="FrontierSurveyDebit", TOOLS="FrontierSurveyKit",
            CARRIED="FrontierSurveyCarried";

    private static Item spur() {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("numismatics:spur"))
                .orElseThrow(()->new IllegalStateException("Нет монеты spur"));
    }
    private static boolean plain(ItemStack stack,Item item) {
        return stack.is(item) && stack.getComponentsPatch().isEmpty();
    }
    private static ChestBlockEntity box(Context c,BlockPos pos) {
        require(c.level().hasChunkAt(pos) && c.level().getWorldBorder().isWithinBounds(pos)
                && c.level().mayInteract(c.actor(),pos) && CourierAccess.permitted(c.level(),c.actor(),new BlockPos[]{pos}),
                "Проверьте доступ к сундуку "+pos.toShortString());
        var chest=SettlementService.farmChest(c.level(),pos,c.actor());
        require(!PrivateEmployment.marked(chest) && !chest.getPersistentData().contains(SettlementImmigration.OWNER),
                "Чужой сундук");
        return chest;
    }

    private static ChestBlockEntity treasury(Context c,SurveyOrder j,boolean reconcile) {
        require(c.town().treasury()!=null && c.town().treasury()==j.till.asLong()
                && !SettlementPayroll.get(c.level()).held(c.town().core())
                && (!reconcile || SettlementService.checkEvidence(c.level(),c.town(),false)),"Проверьте муниципальную кассу");
        return box(c,j.till);
    }
    private static void signature(ChestBlockEntity box,String key,SurveyOrder j) {
        var tag=box.getPersistentData();
        require(tag.hasUUID(key) && j.id.equals(tag.getUUID(key)),"Подменён сундук или отсутствует квитанция");
    }
    private static void clear(ChestBlockEntity box,String key) {
        box.getPersistentData().remove(key);
        box.setChanged();
    }
    // The pinned TFC profile adds an empty heat component even to a brand-new vanilla stick.
    // Never strip a custom name, other data or a non-empty temperature record on return.
    static boolean coldStick(net.minecraft.nbt.CompoundTag image) {
        var patch=image.getCompound("components");
        return "minecraft:stick".equals(image.getString("id")) && patch.size()==1
                && patch.contains("tfc:heat",net.minecraft.nbt.Tag.TAG_COMPOUND)
                && patch.getCompound("tfc:heat").isEmpty();
    }
    private static boolean rod(ChestBlockEntity work) {
        var stack=work.getItem(0);
        return plain(stack,Items.STICK) || stack.is(Items.STICK)
                && stack.save(work.getLevel().registryAccess()) instanceof net.minecraft.nbt.CompoundTag n && coldStick(n);
    }
    private static void supplies(ChestBlockEntity work) {
        require(rod(work) && plain(work.getItem(1),Items.PAPER),
                "В рабочем сундуке нужны палка и лист бумаги в первых двух ячейках");
    }

    static void fund(Context c,SurveyOrder j,boolean apply) {
        var work=box(c,j.work);
        supplies(work);
        var till=treasury(c,j,apply);
        require(!till.getPersistentData().contains(DEBIT) && !work.getPersistentData().contains(TOOLS)
                && !work.getPersistentData().contains(CARRIED),
                "Сначала завершите предыдущий выезд");
        require(SettlementService.balance(c)>=SettlementRoster.required(c.town().vacancies().size())+j.held(),
                "Нужно 4 spur сверх обеспечения зарплат");
        var coin=spur();
        int remaining=j.held();
        int[] take=new int[till.getContainerSize()];
        for (int i=0;i<take.length && remaining>0;i++) {
            var stack=till.getItem(i);
            if (!plain(stack,coin)) continue;
            take[i]=Math.min(remaining,stack.getCount());
            remaining-=take[i];
        }
        require(remaining==0,"Нужны четыре монеты spur без размена");
        if (!apply) return;
        // Single server turn. No writes before geometry, contract, stock and money checks all pass.
        Territory.get(c.level()).book(j,LandDevelopment.limit(c));
        till.getPersistentData().putUUID(DEBIT,j.id);
        work.getPersistentData().putUUID(TOOLS,j.id);
        for (int i=0;i<take.length;i++) if (take[i]>0) till.getItem(i).shrink(take[i]);
        till.setChanged();
        work.setChanged();
    }

    static ChestBlockEntity verifyTill(Context c,SurveyOrder j) {
        var till=treasury(c,j,true);
        signature(till,DEBIT,j);
        return till;
    }
    static void approve(ChestBlockEntity till) { clear(till,DEBIT); }

    private static int slot(ChestBlockEntity chest,Item item,int count) {
        for (int i=0;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.isEmpty() || plain(stack,item) && stack.getCount()+count<=stack.getMaxStackSize()) return i;
        }
        throw new IllegalStateException("Освободите место в казне для возврата");
    }
    private static void restore(ChestBlockEntity box,int slot,Item item,int count) {
        if (box.getItem(slot).isEmpty()) box.setItem(slot,new ItemStack(item,count));
        else box.getItem(slot).grow(count);
        box.setChanged();
    }
    static void refund(Context c,SurveyOrder j) {
        var till=verifyTill(c,j);
        var work=!j.kit && j.visited==0 ? verifiedWork(c,j) : null;
        int n=j.held();
        if (n>0) {
            var coin=spur();
            restore(till,slot(till,coin,n),coin,n);
        }
        if (work!=null) clear(work,TOOLS);
        clear(till,DEBIT);
    }
    private static ChestBlockEntity verifiedWork(Context c,SurveyOrder j) {
        var work=box(c,j.work);
        signature(work,TOOLS,j);
        // A mismatched chunk/territory save must not issue or restore equipment twice.
        if (j.kit) signature(work,CARRIED,j);
        else require(!work.getPersistentData().contains(CARRIED),"Проверьте квитанцию выдачи инструмента");
        return work;
    }
    static void verifyKit(Context c,SurveyOrder j) {
        require(j.kit,"Землемер ещё не получил инструмент");
        verifiedWork(c,j);
    }
    static void collect(Context c,SurveyOrder j) {
        var work=verifiedWork(c,j);
        supplies(work);
        work.getItem(0).shrink(1);
        work.getItem(1).shrink(1);
        work.getPersistentData().putUUID(CARRIED,j.id);
        j.kit=true;
        work.setChanged();
    }
    private static boolean fits(ItemStack stack,Item item) {
        return stack.isEmpty() || plain(stack,item) && stack.getCount()<stack.getMaxStackSize();
    }
    static void deposit(Context c,SurveyOrder j) {
        require(j.canReturn(),"Обход ещё продолжается или рейка уже сдана");
        var work=verifiedWork(c,j);
        var current=work.getItem(0);
        require((current.isEmpty() || rod(work) && current.getCount()<current.getMaxStackSize())
                        && (j.visited!=0 || fits(work.getItem(1),Items.PAPER)),
                "Освободите рабочие ячейки для возврата рейки и бумаги");
        restore(work,0,Items.STICK,1);
        if (j.visited==0) restore(work,1,Items.PAPER,1);
        clear(work,CARRIED);
        clear(work,TOOLS);
        j.returned();
    }
}
