package com.example.examplemod.mixin;

import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.examplemod.ExampleMod;

/**
 * The mod's one Mixin, client only: runs at the end of the title screen's init, each time it
 * opens or the window is resized. Only Mixin classes may live in this package.
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {

    @Inject(method = "init", at = @At("TAIL"))
    private void examplemod$onInit(CallbackInfo ci) {
        ExampleMod.LOGGER.info(ExampleMod.greeting());
    }
}
