package sh.pustka.quench.impl;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Numbers the block and fluid states of everything registered after vanilla's own. Minecraft
 * numbers each block state, and each fluid state, once, as its {@code Blocks} and {@code Fluids}
 * classes load, and chunk packets carry those numbers. A block registered later, by a mod or by
 * Anneal, would have none, and the first chunk holding one would disconnect the client.
 *
 * <p>States are numbered in registry order once mods have registered, so a client and a server
 * with the same mods number them the same way. Block states also get the shape and light cache
 * vanilla builds for its own.
 */
final class StateIds {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private StateIds() {
    }

    static void addMissing() {
        int blockStates = 0;
        for (Block block : BuiltInRegistries.BLOCK) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (Block.BLOCK_STATE_REGISTRY.getId(state) == -1) {
                    Block.BLOCK_STATE_REGISTRY.add(state);
                    state.initCache();
                    blockStates++;
                }
            }
        }
        int fluidStates = 0;
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            for (FluidState state : fluid.getStateDefinition().getPossibleStates()) {
                if (Fluid.FLUID_STATE_REGISTRY.getId(state) == -1) {
                    Fluid.FLUID_STATE_REGISTRY.add(state);
                    fluidStates++;
                }
            }
        }
        if (blockStates > 0 || fluidStates > 0) {
            LOGGER.debug("Numbered {} block states and {} fluid states registered after vanilla's", blockStates, fluidStates);
        }
    }
}
