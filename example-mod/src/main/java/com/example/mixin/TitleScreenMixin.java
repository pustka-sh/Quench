package com.example.mixin;

import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.ExampleMod;

/** Client-only: runs at the end of the title screen's init, each time it opens or resizes. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {

    @Inject(method = "init", at = @At("TAIL"))
    private void examplemod$onInit(CallbackInfo ci) {
        ExampleMod.LOGGER.info("Example Mod's mixin saw the title screen open");
        ExampleMod.crashIfAsked("title");
    }
}
