package sh.pustka.quench.bench.mods.template.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import sh.pustka.quench.bench.mods.template.TemplateMod;

/** Client only: runs every client tick, as mods with per-tick work do. */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void benchmod$onTick(CallbackInfo ci) {
        TemplateMod.hooks++;
    }
}
