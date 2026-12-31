package tfc.destroy.extras.electrolyzer;

import blusunrize.immersiveengineering.api.multiblocks.blocks.MultiblockRegistration;

public final class ElectrolyzerPartBlock extends PoweredPartBlock<ElectrolyzerLogic.State> {
    public ElectrolyzerPartBlock(MultiblockRegistration<ElectrolyzerLogic.State> registration) {
        super(registration, ElectrolyzerLogic.POWER, 300);
    }
}
