package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.LandDevelopment;
import frontier.SettlementPayroll;
import frontier.SettlementService;
import frontier.YardLand;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Disposable upgrade of the saved GUIDE01 yard. Never run the original progression or edit a live team. */
@EventBusSubscriber(modid="frontier_devtest")
public final class Upgrade18 {
    private static final String LOG="FRONTIER UPGRADE18 ";
    private static int clock;
    private static boolean issued;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("frontier-upgrade18").requires(s->s.hasPermission(4))
                .executes(c->{
                    if (issued) return 0;
                    issued=true;
                    level=c.getSource().getServer().overworld();
                    clock=1;
                    return 1;
                }));
    }

    private static Class<?> ftb(String name) throws Exception {
        return Class.forName("dev.ftb.mods.ftbquests.quest."+name);
    }

    private static void book(CompoundTag saved) throws Exception {
        // Old ten checkmarks/item quests must map to the same IDs in the new profile.
        var old=new GuideBook18(OWNER);
        old.restore(saved.copy());
        var file=ftb("ServerQuestFile").getField("INSTANCE").get(null);
        var base=ftb("BaseQuestFile");
        var chapter=base.getMethod("getChapter",long.class).invoke(file,GuideBook18.CHAPTER);
        var quests=(List<?>)ftb("Chapter").getMethod("getQuests").invoke(chapter);
        var team=ftb("TeamData");
        var data=team.getConstructor(UUID.class,base).newInstance(OWNER,file);
        var blank=(CompoundTag)team.getMethod("serializeNBT").invoke(data);
        blank.merge(saved.copy());
        team.getMethod("deserializeNBT",blank.getClass()).invoke(data,blank);
        var q=ftb("Quest");
        var done=team.getMethod("isCompleted",ftb("QuestObject"));
        var open=team.getMethod("areDependenciesComplete",q);
        var set=team.getMethod("setProgress",ftb("task.Task"),long.class);
        int tasks=0, edges=0, prior=0;
        for(var quest:quests) {
            edges+=((Stream<?>)q.getMethod("streamDependencies").invoke(quest)).count();
            tasks+=((List<?>)q.getMethod("getTasksAsList").invoke(quest)).size();
            require(((Collection<?>)q.getMethod("getRewards").invoke(quest)).isEmpty(),"unexpected reward");
            if ((boolean)done.invoke(data,quest)) prior++;
        }
        require(quests.size()==25 && tasks==26 && edges==32 && prior==10,"graph "+quests.size()+"/"+tasks+"/"+edges+"/"+prior);
        System.out.println(LOG+"BOOK nodes=25 tasks=26 edges=32 rewards=0 inherited=10 P7=kept");
        // Resolve remaining branches only through unlocked checkmarks in detached TeamData.
        int added=0;
        while(added<15) {
            int before=added;
            for(var quest:quests) {
                if ((boolean)done.invoke(data,quest) || !(boolean)open.invoke(data,quest)) continue;
                var steps=(List<?>)q.getMethod("getTasksAsList").invoke(quest);
                require(steps.size()==1 && ftb("task.CheckmarkTask").isInstance(steps.getFirst()),"unexpected task");
                set.invoke(data,steps.getFirst(),1L);
                require((boolean)done.invoke(data,quest),"rejected checkmark");
                added++;
            }
            require(added>before,"locked branch");
        }
        require(added==15,"progress count");
        var serialized=(CompoundTag)team.getMethod("serializeNBT").invoke(data);
        var restored=team.getConstructor(UUID.class,base).newInstance(OWNER,file);
        team.getMethod("deserializeNBT",serialized.getClass()).invoke(restored,serialized);
        for(var quest:quests) require((boolean)done.invoke(restored,quest),"round trip");
        new GuideBook18(new UUID(1245,4079)).independent();
        System.out.println(LOG+"PATH unlocked=15 roundtrip=25 detached=true other=empty");
    }

    private static void take(String name,int count,Object a,Object b,Object c,
                                  Object d,Object e,Object f,Object g,Object h,Object i9) {
        Object[] ingredients={a,b,c,d,e,f,g,h,i9};
        var menu=new CraftingMenu(71,owner.getInventory(),ContainerLevelAccess.create(level,CORE.above(12)));
        owner.containerMenu=menu;
        require(menu.stillValid(owner),"bench out of reach "+name);
        require(owner.getInventory().isEmpty(),"unexpected inventory before "+name);
        for(int i=0;i<9;i++) {
            var v=ingredients[i];
            if (v instanceof String s && s.isEmpty()) continue;
            var input=v instanceof ItemStack stack?stack:item((String)v);
            require(input.getCount()==1,"ingredient");
            menu.getSlot(i+1).set(input);
        }
        var result=menu.getSlot(0);
        menu.slotsChanged(menu.getSlot(1).container);
        var recipe=((ResultContainer)result.container).getRecipeUsed();
        var id=ResourceLocation.fromNamespaceAndPath("frontier",name);
        require(recipe!=null && recipe.id().equals(id),"workbench recipe "+name);
        menu.clicked(0,0,ClickType.PICKUP,owner);
        var out=menu.getCarried();
        require(out.getCount()==count && BuiltInRegistries.ITEM.getKey(out.getItem()).equals(id),"pickup "+name);
        for(int i=0;i<=9;i++) require(menu.getSlot(i).getItem().isEmpty(),"unspent "+name+" "+i);
        menu.setCarried(ItemStack.EMPTY);
        owner.containerMenu=owner.inventoryMenu;
        System.out.println(LOG+"TAKE "+name+" count="+count+" slots=empty");
    }

    private static void bench() {
        String p="tfc:wood/planks/oak",r="tfc:metal/rod/wrought_iron",s="minecraft:paper";
        String c="tfc:metal/sheet/copper",b="tfc:burlap_cloth";
        // The frame passed before afc9 failed on the next row. Do not craft it again.
        var frames=item("frontier:factoria_frame").copyWithCount(2);
        take("factoria_roof",3,b,b,b,r,"",r,"","","");
        take("factoria_core",1,r,s,r,p,frames.split(1),p,p,p,p);
        take("market_planner",1,"",s,"",s,r,s,"",s,"");
        take("mailbox",1,p,p,p,c,"",c,"",frames.split(1),"");
        require(frames.isEmpty() && owner.getInventory().isEmpty(),"unexpected return");
        System.out.println(LOG+"CRAFT resultSlot=4 consumed=true roof=3 core=1 planner=1 mailbox=1 suppliedFrames=2 framesLeft=0");
    }

    private static void yard(UUID id) {
        var context=context();
        require(id.equals(YardLand.registered(level,CORE)) && LandDevelopment.limit(context)==16384
                && context.core().turnover()==2 && context.core().soldCategories().size()==2
                && SettlementService.balance(context)==64 && SettlementPayroll.get(level).paidTotal(CORE.asLong())==64,
                "changed yard");
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (clock==0) return;
        try {
            if (clock==1) chunks(true);
            if (clock++<90) return;
            owner=new RestaurantK2.Diner(level,new GameProfile(OWNER,"FrontierBoss"));
            require(!owner.hasPermissions(2) && owner.gameMode.getGameModeForPlayer()==GameType.SURVIVAL,"permissions");
            level.players().add(owner);
            near(CORE);
            var proof=chest(TARGET).getPersistentData().getCompound(GuidePair18.KEY).copy();
            var id=proof.getUUID("Yard");
            yard(id);
            boolean validBook=false;
            try {
                book(proof.getCompound("Book"));
                validBook=true;
            } catch(Exception | AssertionError failure) {
                System.out.println("ASSERTFAIL "+LOG+"book "+failure);
                failure.printStackTrace();
            }
            var table=CORE.above(12);
            require(level.isEmptyBlock(table) && level.setBlock(table,Blocks.CRAFTING_TABLE.defaultBlockState(),3),"bench");
            near(table);
            try {
                bench();
            } finally {
                level.removeBlock(table,false);
                near(CORE);
            }
            yard(id);
            require(proof.equals(chest(TARGET).getPersistentData().getCompound(GuidePair18.KEY)),"changed proof");
            require(validBook,"book incomplete");
            System.out.println(LOG+"PASS yard=II turnover=2 wage=64 reserve=64 source=unchanged id="+id);
        } catch(Throwable ex) {
            System.out.println("ASSERTFAIL "+LOG+ex);
            ex.printStackTrace();
        }
        if(owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        chunks(false);
        clock=0;
    }

    private static void chunks(boolean force) {
        for(int x=100;x<=101;x++) for(int z=99;z<=100;z++) level.setChunkForced(x,z,force);
    }
}
