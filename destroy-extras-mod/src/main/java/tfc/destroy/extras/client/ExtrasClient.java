package tfc.destroy.extras.client;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessFraction;
import tfc.destroy.extras.fluids.ProcessGas;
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
    static void fluids(RegisterClientExtensionsEvent event) {
        for (var gas : ProcessGas.values())
            event.registerFluidType(tinted(gas.tint, false), gas.type());
        for (var fraction : ProcessFraction.values())
            event.registerFluidType(tinted(fraction.tint, fraction == ProcessFraction.FRACTION), fraction.type());
        event.registerFluidType(tinted(0xFFB36C24, true), IdentifiedFluids.ETCHANT_TYPE.get());
    }

    private static IClientFluidTypeExtensions tinted(int tint, boolean byComposition) {
        return new IClientFluidTypeExtensions() {
            @Override public ResourceLocation getStillTexture() { return ResourceLocation.withDefaultNamespace("block/water_still"); }
            @Override public ResourceLocation getFlowingTexture() { return ResourceLocation.withDefaultNamespace("block/water_flow"); }
            @Override public int getTintColor() { return tint; }
            @Override public int getTintColor(FluidStack stack) {
                return byComposition ? MixtureFluid.getTintColor(stack) : tint;
            }
        };
    }

    @SubscribeEvent
    static void screens(RegisterMenuScreensEvent event) {
        event.register(DestroyExtras.ELECTROLYZER_MENU.get(), ElectrolyzerScreen::new);
    }
}
