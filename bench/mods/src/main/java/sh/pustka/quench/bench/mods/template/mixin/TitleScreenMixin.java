package sh.pustka.quench.bench.mods.template.mixin;

import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import sh.pustka.quench.bench.mods.template.TemplateMod;

/** Client only: runs as the title screen opens, as many mods' title screen hooks do. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void benchmod$onTitleScreen(CallbackInfo ci) {
        TemplateMod.hooks++;
    }
}
