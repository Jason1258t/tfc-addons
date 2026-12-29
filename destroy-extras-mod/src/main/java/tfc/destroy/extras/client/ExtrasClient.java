package tfc.destroy.extras.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.reactor.Reactors;

/** Клиентская регистрация: экраны машин. На выделенном сервере класс не загружается. */
@EventBusSubscriber(modid = DestroyExtras.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ExtrasClient {
    private ExtrasClient() {}

    @SubscribeEvent
    static void renderers(net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(DestroyExtras.ETCHING_BATH_BE.get(), EtchingBathRenderer::new);
        event.registerBlockEntityRenderer(DestroyExtras.FLUID_INTERFACE_BE.get(), FluidInterfaceRenderer::new);
        event.registerBlockEntityRenderer(Reactors.BASIC.registration.masterBE().get(), ReactorModuleRenderer::new);
        event.registerBlockEntityRenderer(Reactors.UV.registration.masterBE().get(), ReactorModuleRenderer::new);
        event.registerBlockEntityRenderer(DestroyExtras.ELECTROLYZER.masterBE().get(), ElectrolyzerIndicatorRenderer::new);
    }

    @SubscribeEvent
    static void fluids(net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent event) {
        for (var gas : tfc.destroy.extras.fluids.ProcessGas.values()) {
            event.registerFluidType(new net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions() {
                @Override public net.minecraft.resources.ResourceLocation getStillTexture() { return net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_still"); }
                @Override public net.minecraft.resources.ResourceLocation getFlowingTexture() { return net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_flow"); }
                @Override public int getTintColor() { return gas.tint; }
            }, gas.type());
        }
        event.registerFluidType(new net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions() {
            @Override public net.minecraft.resources.ResourceLocation getStillTexture() { return net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_still"); }
            @Override public net.minecraft.resources.ResourceLocation getFlowingTexture() { return net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_flow"); }
            @Override public int getTintColor() { return 0xFFB36C24; }
            @Override public int getTintColor(net.neoforged.neoforge.fluids.FluidStack stack) { return petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid.getTintColor(stack); }
        }, tfc.destroy.extras.fluids.IdentifiedFluids.ETCHANT_TYPE.get());
    }

    @SubscribeEvent
    static void screens(RegisterMenuScreensEvent event) {
        event.register(DestroyExtras.ELECTROLYZER_MENU.get(), ElectrolyzerScreen::new);
    }
}
