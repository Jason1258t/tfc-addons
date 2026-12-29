package frontier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Vanilla bootstrap, stand-in wheel state, F0 log replay and actual component serialization. No live FL world. */
final class CellarChecks {
    enum Age implements StringRepresentable {
        FRESH, AGED, VINTAGE, UNKNOWN;
        public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    static final class Wheel extends Block {
        static final IntegerProperty COUNT=IntegerProperty.create("count",1,4);
        static final EnumProperty<Age> AGE=EnumProperty.create("age",Age.class);
        static final BooleanProperty AGING=BooleanProperty.create("aging"), RACK=BooleanProperty.create("rack");
        Wheel() {super(BlockBehaviour.Properties.of());}
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
            builder.add(COUNT,AGE,AGING,RACK);
        }
        BlockState state(int count,Age age,boolean aging,boolean rack) {
            return defaultBlockState().setValue(COUNT,count).setValue(AGE,age).setValue(AGING,aging).setValue(RACK,rack);
        }
    }

    static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var id=ResourceLocation.parse("firmalife:gouda_wheel");
        var blocks=BuiltInRegistries.BLOCK;
        var items=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)blocks).unfreeze();
        ((MappedRegistry<?>)items).unfreeze();
        var wheel=Registry.register(blocks,id,new Wheel());
        Item item=Registry.register(items,id,new BlockItem(wheel,new Item.Properties()));
        Item blade=Registry.register(items,ResourceLocation.parse("tfc:stone/knife/igneous_extrusive"),
                new Item(new Item.Properties().durability(10)));
        items.freeze();
        items.bindTags(Map.of(TagKey.create(Registries.ITEM,ResourceLocation.parse("c:tools/knife")),
                List.of(blade.builtInRegistryHolder())));
        blocks.freeze();
        var stack=new ItemStack(item);
        check(CheeseCellar.plain(stack));
        check(!CheeseCellar.plain(stack.copyWithCount(2)));
        check(!CheeseCellar.plain(new ItemStack(Items.CAKE)));
        check(!CheeseCellar.plain(ItemStack.EMPTY));
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("other"));
        check(!CheeseCellar.plain(stack));
        check(CheeseCellar.stage(Blocks.CAKE.defaultBlockState())==null);

        var order=new UUID(18,19);
        var other=new UUID(18,20);
        var chest=Blocks.CHEST.defaultBlockState();
        var be=new ChestBlockEntity(BlockPos.ZERO,chest);
        check(!CheeseCellar.marked(be,order));
        CheeseJob.stamp(be,"OtherData",other);
        CheeseJob.stamp(be,CheeseCellar.MARK,order);
        var lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var restored=BlockEntity.loadStatic(BlockPos.ZERO,chest,be.saveWithFullMetadata(lookup),lookup);
        check(CheeseCellar.marked(restored,order));
        check(SownStrip.marker(restored).getUUID("OtherData").equals(other));
        check(!CheeseCellar.marked(restored,other));
        check(!CheeseCellar.marked(restored,LandBook.NONE));
        check(!CheeseCellar.marked(new ChestBlockEntity(BlockPos.ZERO,chest),order));

        int matrix=0;
        for (var age:Age.values()) for (int count=1;count<=4;count++)
            for (boolean aging:List.of(false,true)) for (boolean rack:List.of(false,true)) {
                matrix++;
                var s=CheeseCellar.stage(wheel.state(count,age,aging,rack));
                for (int n=0;n<=5;n++)
                    check(CheeseSlice.eligible(s,n)==(n==count && !rack && (age==Age.AGED || age==Age.VINTAGE)));
                if (age==Age.UNKNOWN) { check(s==null); continue; }
                check(s.equals(new CheeseCellar.Stage(count,age.getSerializedName(),aging,rack)));
                check(s.whole()==(count==4 && !rack));
                var text=s.describe(10,28);
                check(text.contains(count+" из 4"));
                if (count<4) check(text.contains("после среза"));
                else if (rack) check(text.contains("стойку"));
                else if (age==Age.VINTAGE) check(text.contains("завершена"));
                else if (!aging) check(text.contains("нет сигнала"));
                else check(text.contains("695990"));
            }

        var fresh=CheeseCellar.stage(wheel.state(4,Age.FRESH,true,false));
        var aged=CheeseCellar.stage(wheel.state(4,Age.AGED,true,false));
        check(fresh.describe(28L*24000,28).endsWith(" 24000"));
        check(fresh.describe(695999,28).endsWith(" 1"));
        check(fresh.describe(696000,28).contains("случайного тика"));
        check(aged.describe(0,112).endsWith(" 2712000"));
        check(aged.describe(2711999,112).endsWith(" 1"));
        check(aged.describe(2712000,112).contains("случайного тика"));
        check(aged.describe(-1,112).contains("недоступен"));
        check(fresh.describe(0,1).endsWith(" 48000"));
        check(!fresh.describe(0,0).contains("не менее"));
        check(fresh.describe(0,Integer.MAX_VALUE).endsWith(" 51539607552000"));

        var recorded=Pattern.compile("Block\\{firmalife:gouda_wheel}\\[age=(\\w+),aging=(\\w+),count=(\\d+),rack=(\\w+)]");
        int placed=0,confirmed=0,cut=0;
        for (String line:Files.readAllLines(Path.of(args[0]))) {
            var match=recorded.matcher(line);
            if (!match.find()) continue;
            var state=wheel.state(Integer.parseInt(match.group(3)),Age.valueOf(match.group(1).toUpperCase(Locale.ROOT)),
                    Boolean.parseBoolean(match.group(2)),Boolean.parseBoolean(match.group(4)));
            var stage=CheeseCellar.stage(state);
            if (line.startsWith("use firmalife:gouda_wheel CONSUME") && line.contains("hand=0 minecraft:air")) {
                check(stage.whole() && !stage.aging() && stage.age().equals("fresh"));
                placed++;
            } else if (line.startsWith("cellar ") && stage.aging()) {
                check(stage.equals(fresh));
                confirmed++;
            } else if (line.startsWith("use tfc:stone/knife/")) {
                check(!stage.whole() && stage.count()==3);
                cut++;
            }
        }
        check(placed>0 && confirmed>0 && cut>0);
        cuts(blade,Path.of(args[0]));
        System.out.printf("PASS cellar checks=%d states=%d F0 placed=%d aging=%d cut=%d%n",checks,matrix,placed,confirmed,cut);
    }

    static void cuts(Item blade,Path log) throws Exception {
        var knife=new ItemStack(blade);
        var inventory=new SimpleContainer(41);
        check(CheeseSlice.knife(knife));
        check(!CheeseSlice.knife(new ItemStack(Items.STICK)));
        check(!CheeseSlice.knife(knife.copyWithCount(2)));
        knife.setDamageValue(10);
        check(!CheeseSlice.knife(knife));
        knife.setDamageValue(9);
        check(CheeseSlice.knife(knife));
        var original=knife.copy();
        var output=new ItemStack(Items.BREAD);
        inventory.setItem(0,knife);
        inventory.setItem(1,output);
        var actual=CheeseSlice.withdraw(inventory,knife);
        check(actual.size()==1 && actual.getFirst()==output && inventory.isEmpty());
        check(ItemStack.matches(knife,original));
        check(CheeseSlice.withdraw(inventory,knife).isEmpty());
        var extra=new ItemStack(Items.BOWL);
        inventory.setItem(0,knife);
        inventory.setItem(1,output);
        inventory.setItem(40,extra);
        var disputed=new CheeseSlice.Dispute(CheeseSlice.withdraw(inventory,knife),null);
        check(disputed.held().size()==2 && disputed.held().getFirst()==output && disputed.held().getLast()==extra);
        check(inventory.isEmpty() && ItemStack.matches(knife,original));

        String cut=Files.readAllLines(log).stream().filter(line->line.startsWith("cut {")
                && line.contains("firmalife:food/gouda")).findFirst().orElseThrow();
        CompoundTag image=TagParser.parseTag(cut.substring(4));
        long date=CourierFood.date(image);
        check(date==7056000);
        check(!CheeseSlice.quality(image,null,date));
        var food=image.getCompound("components").getCompound("tfc:food");
        var traits=food.getList("traits",Tag.TAG_STRING);
        for (String age:List.of("aged","vintage")) {
            traits.set(0,StringTag.valueOf("firmalife:"+age));
            check(CheeseSlice.quality(image,age,date));
            check(CheeseSlice.quality(image,null,date+1));
            check(!CheeseSlice.quality(image,age,date+1));
            check(!CheeseSlice.quality(image,null,date-1));
            check(!CheeseSlice.quality(image,age.equals("aged")?"vintage":"aged",date));
            traits.add(StringTag.valueOf("firmalife:fresh"));
            check(!CheeseSlice.quality(image,null,date));
            traits.remove(1);
        }
        food.putLong("creation_date",-4L);
        check(!CheeseSlice.quality(image,null,date));
        food.remove("creation_date");
        check(!CheeseSlice.quality(image,null,date));
    }
}
