package tfc.destroy.extras.metallurgy;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** Защищённый режим. Внутренние операции машины всегда используют исходные пять слотов. */
final class ProcessorItemPort implements IItemHandler {
    private final MetallurgicalProcessorBlockEntity processor;
    private final boolean north;

    ProcessorItemPort(MetallurgicalProcessorBlockEntity processor, boolean north) {
        this.processor = processor;
        this.north = north;
    }

    @Override public int getSlots() { return processor.items.getSlots(); }
    @Override public ItemStack getStackInSlot(int slot) { return processor.items.getStackInSlot(slot); }
    @Override public int getSlotLimit(int slot) { return slot == 2 ? 1 : processor.items.getSlotLimit(slot); }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        if (slot >= 3 || stack.isEmpty()) return false;
        // Гидроксид может служить и затравкой, и сырьём для прокаливания.
        boolean catalyst = processor.isCatalyst(stack);
        boolean seed = catalyst && (north || !processor.isRawMaterial(stack));
        return seed ? slot == 2 : slot < 2;
    }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (!isItemValid(slot, stack)) return stack;
        if (slot == 2) {
            if (!getStackInSlot(slot).isEmpty()) return stack;
            if (!processor.items.insertItem(slot, stack.copyWithCount(1), simulate).isEmpty()) return stack;
            return stack.copyWithCount(stack.getCount() - 1);
        }
        // Одна линия не должна занимать и второй слот, когда первая стопка заполнена.
        if (getStackInSlot(slot).isEmpty() && ItemStack.isSameItemSameComponents(getStackInSlot(1 - slot), stack))
            return stack;
        return processor.items.insertItem(slot, stack, simulate);
    }

    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        return slot < 3 ? ItemStack.EMPTY : processor.items.extractItem(slot, amount, simulate);
    }
}
