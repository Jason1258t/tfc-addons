package tfc.destroy.extras.metallurgy;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.IItemHandler;
import tfc.destroy.bridge.electric.ProcessPowerDevice;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** Атомарный универсальный контур: обжиг, выщелачивание, очистка и электролиз задаются JSON. */
public final class MetallurgicalProcessorBlockEntity extends BlockEntity implements IHaveGoggleInformation {
    public final FluidTank input = tank();
    public final FluidTank reagent = tank();
    public final FluidTank output = tank();
    public final FluidTank secondaryOutput = tank();
    public final ItemStackHandler items = new ItemStackHandler(5) {
        @Override public boolean isItemValid(int slot, ItemStack stack) { return slot < 3; }
        @Override protected void onContentsChanged(int slot) {
            if (slot < 3) inputsChanged();
            if (slot >= 2 && level instanceof ServerLevel) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
            setChanged();
        }
    };
    private final IItemHandler automation = new ProcessorItemPort(this, false);
    private final IItemHandler northPort = new ProcessorItemPort(this, true);
    private boolean automationEnabled;
    private ProcessPowerDevice device;
    private RecipeManager recipeManager;
    private RecipeHolder<MetallurgyRecipe> recipe;
    private ResourceLocation recipeId;
    private ResourceLocation syncedRecipeId;
    private long nextRecipeScan;
    private MetallurgyStatus status = MetallurgyStatus.IDLE;
    public int progress;
    public int batches;

    public MetallurgicalProcessorBlockEntity(BlockPos pos, BlockState state) {
        super(DestroyExtras.METALLURGY_BE.get(), pos, state);
    }

    private FluidTank tank() {
        return new FluidTank(8000) {
            @Override public void setFluid(FluidStack fluid) {
                super.setFluid(fluid);
                onContentsChanged();
            }
            @Override protected void onContentsChanged() {
                if (this == input || this == reagent) inputsChanged();
                setChanged();
            }
        };
    }

    private void inputsChanged() {
        // При загрузке NBT выбор ещё не восстановлен. Сверяем его с менеджером на первом тике.
        if (recipe != null && (progress == 0 || !hasItems(recipe.value()) || !hasFluids(recipe.value())))
            clearSelection();
        nextRecipeScan = 0;
    }

    public boolean automationEnabled() { return automationEnabled; }

    public void setAutomationEnabled(boolean enabled) {
        if (automationEnabled == enabled) return;
        automationEnabled = enabled;
        setChanged();
        if (level != null) {
            level.invalidateCapabilities(worldPosition);
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    public IItemHandler itemPort(Direction side) {
        if (!automationEnabled) return items;
        return side == Direction.NORTH ? northPort : automation;
    }

    boolean isCatalyst(ItemStack stack) {
        if (level == null) return false;
        for (var holder : level.getRecipeManager().getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get())) {
            Item catalyst = holder.value().catalystItem();
            if (catalyst != null && stack.is(catalyst)) return true;
        }
        return false;
    }

    boolean isRawMaterial(ItemStack stack) {
        if (level == null) return false;
        for (var holder : level.getRecipeManager().getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get()))
            for (var ingredient : holder.value().getIngredients()) if (ingredient.test(stack)) return true;
        return false;
    }

    public void tick() {
        if (!(level instanceof ServerLevel server)) return;
        MetallurgyStatus previous = status;
        if (device == null || !device.isValid()) device = DevicesSavedData.load(server).getDevice(worldPosition, ProcessPowerDevice.class);
        if (device == null) { status = MetallurgyStatus.FAULT; sync(previous); return; }
        selectRecipe(server.getRecipeManager());
        if (recipe == null) {
            device.setActive(false);
            progress = 0;
            status = MetallurgyStatus.IDLE;
            sync(previous);
            return;
        }
        MetallurgyRecipe value = recipe.value();
        device.setRating(value.voltage(), value.current());
        boolean inputs = hasItems(value) && hasFluids(value);
        boolean outputs = inputs && canComplete(value);
        device.setActive(outputs);
        if (!inputs) {
            progress = 0;
            status = MetallurgyStatus.IDLE;
        } else if (!outputs) status = MetallurgyStatus.BLOCKED_OUTPUT;
        else if (!device.hasWorkingPower()) status = MetallurgyStatus.WAITING_FOR_POWER;
        else status = MetallurgyStatus.RUNNING;
        if (!outputs || !device.hasWorkingPower()) { sync(previous); return; }
        progress++;
        if (progress < value.getProcessingDuration()) { setChanged(); sync(previous); return; }
        int slots = inputSlots(value);
        if (slots < 0 || !canComplete(value)) {
            status = MetallurgyStatus.BLOCKED_OUTPUT;
            sync(previous);
            return;
        }
        completeFluids(value);
        consumeItems(slots);
        outputItems(value);
        damageCatalyst(value);
        clearSelection();
        batches++;
        status = MetallurgyStatus.IDLE;
        setChanged();
        sync(previous);
    }

    private int inputSlots(MetallurgyRecipe value) {
        return BatchRules.slots(value.getIngredients(), items.getStackInSlot(0), items.getStackInSlot(1), Ingredient::test);
    }

    private boolean hasItems(MetallurgyRecipe value) {
        if (inputSlots(value) < 0) return false;
        Item catalyst = value.catalystItem();
        return catalyst == null || items.getStackInSlot(2).is(catalyst);
    }

    private MetallurgyRecipe plannedRecipe;
    private FluidStack plannedFeed = FluidStack.EMPTY, plannedGas = FluidStack.EMPTY;
    private List<FluidStack> products = List.of();

    private List<FluidStack> fluidProducts(MetallurgyRecipe value) {
        if (!value.regeneration()) return value.getFluidResults();
        if (plannedRecipe != value || !FluidStack.matches(plannedFeed, input.getFluid())
            || !FluidStack.matches(plannedGas, reagent.getFluid())) {
            plannedRecipe = value;
            plannedFeed = input.getFluid().copy();
            plannedGas = reagent.getFluid().copy();
            products = EtchantRegeneration.plan(value, plannedFeed, plannedGas);
        }
        return products;
    }

    private boolean hasFluids(RecipeHolder<MetallurgyRecipe> holder) {
        // Старая копия datapack с фиксированными выходами на этих ID небезопасна.
        if (!holder.value().regeneration() && (holder.id().equals(DestroyExtras.rl("metallurgy/regenerate_etchant"))
            || holder.id().equals(DestroyExtras.rl("metallurgy/regenerate_etchant_l1")))) return false;
        return hasFluids(holder.value());
    }

    private boolean hasFluids(MetallurgyRecipe value) {
        if (value.regeneration()) return fluidProducts(value).size() == 2;
        List<SizedFluidIngredient> ingredients = value.getFluidIngredients();
        FluidTank[] tanks = {input, reagent};
        for (int i = 0; i < ingredients.size(); i++) {
            SizedFluidIngredient ingredient = ingredients.get(i);
            if (tanks[i].getFluidAmount() < ingredient.amount() || !ingredient.test(tanks[i].getFluid())) return false;
        }
        return true;
    }

    private boolean canComplete(MetallurgyRecipe value) {
        if (!hasItems(value) || !hasFluids(value)) return false;
        FluidTank[] inputs = {input, reagent};
        List<SizedFluidIngredient> ingredients = value.getFluidIngredients();
        for (int i = 0; i < ingredients.size(); i++) {
            if (inputs[i].drain(ingredients.get(i).amount(), FluidTank.FluidAction.SIMULATE).getAmount() != ingredients.get(i).amount()) return false;
        }
        FluidTank[] outputs = {output, secondaryOutput};
        List<FluidStack> results = fluidProducts(value);
        for (int i = 0; i < results.size(); i++) if (outputs[i].fill(results.get(i).copy(), FluidTank.FluidAction.SIMULATE) != results.get(i).getAmount()) return false;
        List<ProcessingOutput> itemResults = value.getRollableResults();
        for (int i = 0; i < itemResults.size(); i++) if (!canInsert(3 + i, itemResults.get(i).getStack())) return false;
        return true;
    }

    private boolean canInsert(int slot, ItemStack stack) {
        ItemStack existing = items.getStackInSlot(slot);
        return existing.isEmpty() || ItemStack.isSameItemSameComponents(existing, stack)
            && existing.getCount() + stack.getCount() <= stack.getMaxStackSize();
    }

    private void completeFluids(MetallurgyRecipe value) {
        List<FluidStack> results = fluidProducts(value);
        FluidTank[] inputs = {input, reagent};
        List<SizedFluidIngredient> ingredients = value.getFluidIngredients();
        for (int i = 0; i < ingredients.size(); i++) inputs[i].drain(ingredients.get(i).amount(), FluidTank.FluidAction.EXECUTE);
        FluidTank[] outputs = {output, secondaryOutput};
        for (int i = 0; i < results.size(); i++) outputs[i].fill(results.get(i).copy(), FluidTank.FluidAction.EXECUTE);
    }

    private void consumeItems(int slots) {
        for (int i = 0; i < 2; i++) if ((slots & (1 << i)) != 0) items.extractItem(i, 1, false);
    }

    private void outputItems(MetallurgyRecipe value) {
        List<ProcessingOutput> results = value.getRollableResults();
        for (int i = 0; i < results.size(); i++) {
            ItemStack stack = results.get(i).getStack().copy();
            ItemStack existing = items.getStackInSlot(3 + i);
            if (existing.isEmpty()) items.setStackInSlot(3 + i, stack);
            else { existing.grow(stack.getCount()); items.setStackInSlot(3 + i, existing); }
        }
    }

    private void damageCatalyst(MetallurgyRecipe value) {
        ItemStack stack = items.getStackInSlot(2);
        if (value.catalystItem() != null && stack.isDamageableItem()) {
            stack.setDamageValue(Math.min(stack.getMaxDamage(), stack.getDamageValue() + 1));
            items.setStackInSlot(2, stack);
        }
    }

    private void selectRecipe(RecipeManager manager) {
        if (recipeManager != manager) { recipeManager = manager; recipe = null; nextRecipeScan = 0; }
        // Замена жидкости и устаревшая запись мира не должны навсегда закреплять старый рецепт.
        if (recipe != null && hasItems(recipe.value()) && hasFluids(recipe.value())) return;
        if (recipe != null) clearSelection();
        if (level == null || level.getGameTime() < nextRecipeScan) return;
        nextRecipeScan = level.getGameTime() + 20;
        var best = BatchRules.select(manager.getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get()),
            recipeId, progress, candidate -> hasItems(candidate.value()) && hasFluids(candidate),
            RecipeHolder::id, candidate -> candidate.value().priority());
        if (best != null) setRecipe(best);
        else if (recipeId != null || progress != 0) clearSelection();
    }

    private void clearSelection() {
        recipe = null;
        recipeId = null;
        nextRecipeScan = 0;
        progress = 0;
        setChanged();
    }

    private void setRecipe(RecipeHolder<MetallurgyRecipe> value) {
        if (!value.id().equals(recipeId)) progress = 0;
        recipe = value;
        recipeId = value.id();
    }

    private void sync(MetallurgyStatus previous) {
        if (level != null && (status != previous || !Objects.equals(syncedRecipeId, recipeId))) {
            syncedRecipeId = recipeId;
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    public MetallurgyStatus status() { return status; }
    public ResourceLocation recipeId() { return recipeId; }
    public ProcessPowerDevice device() { return device; }

    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        tooltip.add(Component.translatable("goggles.destroy_extras.metallurgy.status", status.text()));
        tooltip.add(automationEnabled ? Component.translatable("goggles.destroy_extras.metallurgy.protected")
            : Component.translatable("goggles.destroy_extras.metallurgy.shared"));
        tooltip.add(Component.translatable("goggles.destroy_extras.metallurgy.slots",
            describeSlot(2), describeSlot(3), describeSlot(4)));
        if (level != null && recipeId != null) {
            var selected = level.getRecipeManager().byKey(recipeId).orElse(null);
            if (selected != null && selected.value() instanceof MetallurgyRecipe value)
                tooltip.add(Component.translatable("goggles.destroy_extras.metallurgy.power", value.voltage(), value.current()));
            if (sneaking) tooltip.add(Component.literal(recipeId.toString()));
        }
        return true;
    }
    private Component describeSlot(int slot) {
        ItemStack stack = items.getStackInSlot(slot);
        return stack.isEmpty() ? Component.literal("—") : stack.getHoverName().copy().append(" ×" + stack.getCount());
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        CompoundTag data = saveCustomOnly(level.registryAccess());
        BlockEntity.addEntityType(data, getType());
        builder.set(DataComponents.BLOCK_ENTITY_DATA, net.minecraft.world.item.component.CustomData.of(data));
    }
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Input", input.writeToNBT(registries, new CompoundTag()));
        tag.put("Reagent", reagent.writeToNBT(registries, new CompoundTag()));
        tag.put("Output", output.writeToNBT(registries, new CompoundTag()));
        tag.put("SecondaryOutput", secondaryOutput.writeToNBT(registries, new CompoundTag()));
        tag.put("Items", items.serializeNBT(registries));
        tag.putInt("Progress", progress);
        tag.putInt("Batches", batches);
        tag.putBoolean("ProtectedAutomation", automationEnabled);
        tag.putString("Status", status.id());
        if (recipeId != null) tag.putString("Recipe", recipeId.toString());
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        input.readFromNBT(registries, tag.getCompound("Input"));
        reagent.readFromNBT(registries, tag.getCompound("Reagent"));
        output.readFromNBT(registries, tag.getCompound("Output"));
        secondaryOutput.readFromNBT(registries, tag.getCompound("SecondaryOutput"));
        items.deserializeNBT(registries, tag.getCompound("Items"));
        progress = tag.getInt("Progress");
        batches = tag.getInt("Batches");
        automationEnabled = tag.getBoolean("ProtectedAutomation");
        recipeId = tag.contains("Recipe") ? ResourceLocation.tryParse(tag.getString("Recipe")) : null;
        recipe = null;
        recipeManager = null;
        device = null;
        status = MetallurgyStatus.IDLE;
        for (MetallurgyStatus saved : MetallurgyStatus.values())
            if (saved.id().equals(tag.getString("Status"))) status = saved;
    }
}
