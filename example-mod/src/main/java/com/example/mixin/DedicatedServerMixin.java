package com.example.mixin;

import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.example.ExampleMod;

/** Dedicated-server-only: runs as the server starts initializing. */
@Mixin(DedicatedServer.class)
public abstract class DedicatedServerMixin {

    @Inject(method = "initServer", at = @At("HEAD"))
    private void examplemod$onInitServer(CallbackInfoReturnable<Boolean> cir) {
        ExampleMod.LOGGER.info("Example Mod's mixin: the dedicated server is starting");
        ExampleMod.crashIfAsked("server");
    }
}
