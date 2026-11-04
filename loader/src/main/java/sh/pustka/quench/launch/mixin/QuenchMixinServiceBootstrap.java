package sh.pustka.quench.launch.mixin;

import org.spongepowered.asm.service.IMixinServiceBootstrap;

/** Tells Mixin which service class is Quench's; listed in {@code META-INF/services}. */
public final class QuenchMixinServiceBootstrap implements IMixinServiceBootstrap {

    @Override
    public String getName() {
        return "Quench";
    }

    @Override
    public String getServiceClassName() {
        return QuenchMixinService.class.getName();
    }

    @Override
    public void bootstrap() {
    }
}
