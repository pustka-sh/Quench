package net.minecraft.client;

import net.minecraft.SharedConstants;

public class Minecraft {
    // Private like vanilla's; title() exposes it to tests
    private String createTitle() {
        return "Minecraft " + SharedConstants.getCurrentVersion().name();
    }

    public String title() {
        return createTitle();
    }
}
