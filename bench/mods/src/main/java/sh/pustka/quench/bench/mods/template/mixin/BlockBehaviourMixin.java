package sh.pustka.quench.bench.mods.template.mixin;

import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import sh.pustka.quench.bench.mods.template.TemplateMod;

/** Both sides: runs as every block is made, as mods hooking block properties do. */
@Mixin(BlockBehaviour.class)
public abstract class BlockBehaviourMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void benchmod$onBlock(CallbackInfo ci) {
        TemplateMod.hooks++;
    }
}
