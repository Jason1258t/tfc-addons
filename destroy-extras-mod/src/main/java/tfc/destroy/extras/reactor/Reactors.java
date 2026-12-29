package tfc.destroy.extras.reactor;

import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.neoforge.registries.DeferredItem;
import org.apache.commons.lang3.mutable.MutableObject;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.electrolyzer.ExtrasMultiblockBuilder;
import tfc.destroy.extras.electrolyzer.PoweredPartBlock;

public final class Reactors {
    public static ReactorMultiblock BASIC, UV;
    public static final DeferredItem<Item> HEATER = module("heater"), COOLER = module("cooler"),
        VACUUM = module("vacuum"), COMPRESSOR = module("compressor");

    private Reactors() {}
    private static DeferredItem<Item> module(String name) {
        return DestroyExtras.ITEMS.register("reactor_" + name, () -> new Item(new Item.Properties().stacksTo(1)));
    }
    public static void register() {
        controller("reactor_controller");
        controller("uv_reactor_controller");
        BASIC = create("reactor", false);
        UV = create("uv_reactor", true);
    }
    private static void controller(String id) {
        var controller = DestroyExtras.BLOCKS.register(id,
            () -> new Block(BlockBehaviour.Properties.of().strength(3F).requiresCorrectToolForDrops()));
        DestroyExtras.ITEMS.registerSimpleBlockItem(controller);
    }
    private static ReactorMultiblock create(String name, boolean uv) {
        var ref = new MutableObject<ReactorMultiblock>();
        var registration = new ExtrasMultiblockBuilder<>(new ReactorLogic(uv), name)
            .notMirrored().structure(ref::getValue)
            .defaultBEs(DestroyExtras.BLOCK_ENTITIES)
            .customBlock(DestroyExtras.BLOCKS, DestroyExtras.ITEMS,
                mb -> new PoweredPartBlock<>(mb, ReactorMultiblock.POWER, ReactorLogic.VOLTAGE), b -> new BlockItem(b, new Item.Properties()))
            .build();
        ref.setValue(new ReactorMultiblock(name, registration));
        MultiblockHandler.registerMultiblock(ref.getValue());
        return ref.getValue();
    }
}
