package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** C1 disposable fixture only. The driver owns and terminates the child JVM, never this mod. */
@EventBusSubscriber(modid="frontier_devtest")
public final class C2ServerTest {
    private static final BlockPos MAIN=new BlockPos(2,200,2), OTHER=new BlockPos(11,200,2);
    private static final BlockPos CHEST=MAIN.east(2), NEW=new BlockPos(30,200,1);

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("frontier.c2.disposable")) return;
        var root=Commands.literal("frontierc2").requires(s->s.hasPermission(4));
        for (String step:new String[]{"fund","arm","held","move","moved","missing","returned","unloaded"}) {
            root.then(Commands.literal(step).executes(ctx->{
                var source=ctx.getSource();
                var level=source.getLevel();
                try {
                    run(level,step);
                    source.sendSuccess(()->Component.literal("C2 PASS "+step+" tick="+level.getGameTime()),true);
                    return 1;
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    source.sendFailure(Component.literal("C2 FAIL "+step+" "+failure));
                    return 0;
                }
            }));
        }
        event.getDispatcher().register(root);
    }

    private static void run(ServerLevel level,String step) {
        var roster=SettlementRoster.get(level);
        var book=SettlementPayroll.get(level);
        var town=roster.town(MAIN.asLong());
        long core=MAIN.asLong();
        require(!roster.quarantined() && !book.quarantined() && town.residents().size()==30
                && town.owner().equals(UUID.fromString("c1000000-0000-4000-8000-000000000001")));
        if (step.equals("unloaded")) {
            require(!level.hasChunkAt(NEW) && book.paidTotal(core)==2880 && !book.held(core));
            return;
        }
        var owner=FakePlayerFactory.get(level,new GameProfile(town.owner(),"FrontierC1"));
        owner.setPos(2,200,3);
        var c=SettlementService.context(owner,MAIN,false);
        var pos=BlockPos.of(town.treasury());
        var chest=(ChestBlockEntity)level.getBlockEntity(pos);
        int coins=chest.getItem(0).getCount();
        long debt=book.accounts(core).stream().mapToLong(SettlementPayroll.Account::owed).sum();
        int other=((ChestBlockEntity)level.getBlockEntity(OTHER.east(2))).getItem(0).getCount();
        System.out.println("C2 town="+town.id()+" day="+level.getDayTime()/24000+" paid="+book.paidTotal(core)
                +" owed="+debt+" cog="+coins+" HELD="+book.held(core)+" neighbour="+other+" treasury="+pos);
        require(!book.held(OTHER.asLong()) && book.writtenOff(core)==0);
        switch (step) {
            case "move" -> {
                level.setBlock(NEW,Blocks.CHEST.defaultBlockState(),3);
                fund((ChestBlockEntity)level.getBlockEntity(NEW));
                SettlementService.bindTreasury(c,NEW);
                require(town.treasury()==NEW.asLong());
            }
            case "moved","returned" -> {
                require(!book.held(core) && pos.equals(NEW) && coins==9 && debt==0
                        && book.paidTotal(core)==4864 && other==57);
                require(SettlementPayroll.readSnapshot(TreasuryReceipts.read(PayrollReceipts.read(level,CHEST),core)).paidTotal()==2880);
                require(SettlementPayroll.readSnapshot(TreasuryReceipts.read(PayrollReceipts.read(level,NEW),core)).paidTotal()==4864);
                for (var r:town.residents()) {
                    var found=EasyNpcBridge.find(r.npc(),level);
                    var id=new VisitorIdentity(r.npc(),town.owner(),level.dimension().location().toString(),MAIN);
                    require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(id,level,found.handle())
                            && EasyNpcBridge.entity(found.handle())!=null && book.account(r.npc()).settledDay()==3);
                }
            }
            case "missing" -> require(!EasyNpcBridge.availability().available() && coins==40 && debt==64
                    && book.paidTotal(core)==2880 && other==58);
            case "fund" -> { require(coins==0 && pos.equals(CHEST)); fund(chest); }
            case "arm" -> {
                require(Boolean.getBoolean("frontier.c2.interrupt") && coins==40 && pos.equals(CHEST));
                // Keep the neighbour out of this interrupted tick. The driver already flushed the intact world.
                var neighbour=roster.town(OTHER.asLong());
                level.setBlock(BlockPos.of(neighbour.vacancies().getFirst().work()),Blocks.AIR.defaultBlockState(),3);
                var probe=new ChestBlockEntity(pos,chest.getBlockState()) {
                    @Override public void setChanged() {
                        super.setChanged();
                        if (getLevel()!=null && getItem(0).getCount()<40 && getItem(0).getCount()>=38) {
                            System.out.println("C2 INTERRUPT after shrink cog="+getItem(0).getCount()
                                    +" book="+book.paidTotal(core)+" tick="+level.getGameTime());
                            System.out.flush();
                            try { new CountDownLatch(1).await(25,TimeUnit.SECONDS); }
                            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                        }
                    }
                };
                probe.setItem(0,chest.getItem(0).copy());
                level.setBlockEntity(probe);
                require(level.getBlockEntity(pos)==probe);
            }
            case "held" -> {
                require(book.held(core) && coins==40 && debt==64 && book.paidTotal(core)==2880 && other==57);
                try { SettlementService.resolvePayroll(c); throw new AssertionError("blind resolution"); }
                catch (IllegalArgumentException expected) { require(expected.getMessage().contains("HELD")); }
                require(book.held(core));
            }
            default -> throw new AssertionError(step);
        }
    }

    private static void fund(ChestBlockEntity chest) {
        chest.setItem(0,new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog")),40));
        chest.setChanged();
    }

    private static void require(boolean valid) { if (!valid) throw new AssertionError(); }
}
