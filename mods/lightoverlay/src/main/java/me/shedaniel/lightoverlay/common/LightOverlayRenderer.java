// Changed for Quench: draws through Quench's world overlay, once a client tick, rather than through
// its own render pipeline each frame. The light levels are text facing the camera rather than lying
// on the ground, and nothing is culled to the view, since the API has no view frustum.
package me.shedaniel.lightoverlay.common;

import me.shedaniel.lightoverlay.common.LightOverlayTicker.ChunkData;
import sh.pustka.quench.api.client.WorldOverlay;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QPos;

import java.util.Map;

public class LightOverlayRenderer {
    public LightOverlayTicker ticker;

    public LightOverlayRenderer(LightOverlayTicker ticker) {
        this.ticker = ticker;
    }

    public void render(WorldOverlay overlay, QPlayer playerEntity) {
        if (LightOverlay.enabled) {
            QPos playerPos = playerEntity.blockPos();
            int playerPosX = playerPos.x() >> 4;
            int playerPosY = playerPos.y() >> 5;
            int playerPosZ = playerPos.z() >> 4;
            int chunkRange = LightOverlay.getChunkRange();

            if (LightOverlay.showNumber) {
                renderLevels(overlay, playerPos, playerPosX, playerPosY, playerPosZ, chunkRange);
            } else {
                renderCrosses(overlay, playerPos, playerPosX, playerPosY, playerPosZ, chunkRange);
            }
        }
    }

    private void renderLevels(WorldOverlay overlay, QPos playerPos, int playerPosX, int playerPosY, int playerPosZ, int chunkRange) {
        for (Map.Entry<CubicChunkPos, ChunkData> entry : ticker.CHUNK_MAP.entrySet()) {
            CubicChunkPos chunkPos = entry.getKey();
            if (LightOverlay.caching && (Math.abs(chunkPos.x - playerPosX) > chunkRange || Math.abs(chunkPos.y - playerPosY) > Math.max(1, chunkRange >> 1) || Math.abs(chunkPos.z - playerPosZ) > chunkRange)) {
                continue;
            }
            ChunkData data = entry.getValue();
            for (int i = 0; i < data.size; i++) {
                if (closerThan(data.xs[i], data.ys[i], data.zs[i], playerPos, LightOverlay.reach)) {
                    renderLevel(overlay, data.xs[i], data.tops[i], data.zs[i], data.values[i]);
                }
            }
        }
    }

    public void renderLevel(WorldOverlay overlay, int x, float top, int z, byte level) {
        String text = String.valueOf(level);
        int color = level > LightOverlay.higherCrossLevel ? 0xff042404 : (LightOverlay.lowerCrossLevel >= 0 && level > LightOverlay.lowerCrossLevel ? 0xff0066ff : 0xff731111);
        // Centered a little above the ground, as the text stands up rather than lying on it
        overlay.text(text, x + 0.5, top + 0.25, z + 0.5, color);
    }

    private void renderCrosses(WorldOverlay overlay, QPos playerPos, int playerPosX, int playerPosY, int playerPosZ, int chunkRange) {
        for (Map.Entry<CubicChunkPos, ChunkData> entry : ticker.CHUNK_MAP.entrySet()) {
            CubicChunkPos chunkPos = entry.getKey();
            if (LightOverlay.caching && (Math.abs(chunkPos.x - playerPosX) > chunkRange || Math.abs(chunkPos.y - playerPosY) > Math.max(1, chunkRange >> 1) || Math.abs(chunkPos.z - playerPosZ) > chunkRange)) {
                continue;
            }

            ChunkData data = entry.getValue();
            for (int i = 0; i < data.size; i++) {
                byte crossType = data.values[i];
                if (closerThan(data.xs[i], data.ys[i], data.zs[i], playerPos, LightOverlay.reach)) {
                    int color = switch (crossType) {
                        case LightOverlay.CROSS_RED -> LightOverlay.redColor;
                        case LightOverlay.CROSS_YELLOW -> LightOverlay.yellowColor;
                        default -> LightOverlay.secondaryColor;
                    };
                    renderCross(overlay, data.xs[i], data.tops[i], data.zs[i], color);
                }
            }
        }
    }

    public void renderCross(WorldOverlay overlay, int x, float top, int z, int color) {
        int argb = 0xFF000000 | color;
        double y = top + .005;
        overlay.line(x + .01, y, z + .01, x + .99, y, z + .99, argb, LightOverlay.lineWidth);
        overlay.line(x + .99, y, z + .01, x + .01, y, z + .99, argb, LightOverlay.lineWidth);
    }

    /** As Minecraft's BlockPos.closerThan, which the renderer upstream checks each position with. */
    private static boolean closerThan(int x, int y, int z, QPos playerPos, double distance) {
        long dx = x - playerPos.x();
        long dy = y - playerPos.y();
        long dz = z - playerPos.z();
        return dx * dx + dy * dy + dz * dz < distance * distance;
    }
}
