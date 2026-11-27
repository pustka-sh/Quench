package sh.pustka.quench.impl.client;

import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import sh.pustka.quench.api.client.WorldOverlay;
import sh.pustka.quench.api.world.QPos;

/**
 * The world overlay over Minecraft's gizmos, its own way of drawing debug lines, boxes and text.
 * 26.3 collects them during each client tick and draws that tick's until the next, every frame,
 * whether or not a debug screen is on; the overlay event fires inside the tick, where they're collected.
 */
public final class WorldOverlayImpl implements WorldOverlay {
    public static final WorldOverlayImpl INSTANCE = new WorldOverlayImpl();

    private WorldOverlayImpl() {
    }

    @Override
    public void line(double x1, double y1, double z1, double x2, double y2, double z2, int color) {
        Gizmos.line(new Vec3(x1, y1, z1), new Vec3(x2, y2, z2), color);
    }

    @Override
    public void line(double x1, double y1, double z1, double x2, double y2, double z2, int color, float width) {
        Gizmos.line(new Vec3(x1, y1, z1), new Vec3(x2, y2, z2), color, width);
    }

    @Override
    public void box(QPos pos, int color) {
        Gizmos.cuboid((BlockPos) (Object) pos, GizmoStyle.stroke(color));
    }

    @Override
    public void box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int color) {
        Gizmos.cuboid(new AABB(minX, minY, minZ, maxX, maxY, maxZ), GizmoStyle.stroke(color));
    }

    @Override
    public void text(String text, double x, double y, double z, int color) {
        Gizmos.billboardText(text, new Vec3(x, y, z), TextGizmo.Style.forColorAndCentered(color));
    }
}
