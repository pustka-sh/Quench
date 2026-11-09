package net.minecraft.client.gui.screens;

import net.minecraft.util.Util;

/** Like vanilla's: tick() starts the fade-out once loading is done, which here it always is. */
public class LoadingOverlay {
    private long fadeOutStart = -1L;

    public void tick() {
        if (this.fadeOutStart == -1L) {
            this.fadeOutStart = Util.getMillis();
        }
    }

    public long fadeOutStart() {
        return fadeOutStart;
    }
}
