package com.example.fakemod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Appends to the fake game's title, on top of Quench's own patch to the same class. */
@Mixin(targets = "net.minecraft.client.Minecraft")
public abstract class FakeMinecraftMixin {

    @Inject(method = "title", at = @At("RETURN"), cancellable = true)
    private void fakemod$title(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(cir.getReturnValue() + " + mixin");
    }
}
