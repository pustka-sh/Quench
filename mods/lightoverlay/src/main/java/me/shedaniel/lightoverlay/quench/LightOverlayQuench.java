// New for Quench, in place of upstream's Fabric glue: its LightOverlayImpl, which hooked the renderer
// into Fabric API's world render events, and its Mixin into Connection, which queued chunks again as
// packets changed their blocks or light.
package me.shedaniel.lightoverlay.quench;

import me.shedaniel.lightoverlay.common.CubicChunkPos;
import me.shedaniel.lightoverlay.common.LightOverlay;
import sh.pustka.quench.api.ClientModInitializer;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.client.ClientSectionChangeEvent;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.WorldOverlayEvent;

public class LightOverlayQuench implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        LightOverlay.register();
    }

    /** After each client tick, as Architectury's {@code CLIENT_POST} runs the ticker upstream. */
    @Listen
    static void onClientTick(ClientTickEvent.End event) {
        if (LightOverlay.enableOverlay != null) {
            LightOverlay.ticker.tick(event.client());
        }
    }

    @Listen
    static void onWorldOverlay(WorldOverlayEvent event) {
        QClient.get().player().ifPresent(player -> LightOverlay.renderer.render(event.overlay(), player));
    }

    /**
     * A section changed: the 32-block-tall chunk Light Overlay works in that holds it is worked out
     * again. Minecraft marks the sections around a changed block too, so neighbors come with it.
     */
    @Listen
    static void onSectionChange(ClientSectionChangeEvent event) {
        if (LightOverlay.enabled && LightOverlay.caching) {
            LightOverlay.ticker.chunkChanged(new CubicChunkPos(event.sectionX(), event.sectionY() >> 1, event.sectionZ()));
        }
    }
}
