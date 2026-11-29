package sh.pustka.quench.installer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;

import javax.imageio.ImageIO;

/**
 * Quench's icon for launchers: a 16-pixel ingot, glowing at one end and quenched to steel at the
 * other, drawn at 8 times the size in Minecraft's blocky style. It's drawn here rather than
 * shipped, so there's no image file to keep in step.
 */
final class QuenchIcon {
    /** One row per line; letters pick a color from {@link #color}, '.' is transparent. */
    private static final String[] PIXELS = {
            "................",
            "................",
            "................",
            "................",
            "................",
            "......kkkkkkkk..",
            "....kkHHhhSSskk.",
            "...kYYOOhhSSssk.",
            "..kYYOOOrrBBssk.",
            "..kYOOOrrrBBbbk.",
            "..kOOrrrddBBbbk.",
            "...kkrrddddbbkk.",
            ".....kkkkkkkk...",
            "................",
            "................",
            "................",
    };
    private static final int SCALE = 8;

    private QuenchIcon() {
    }

    private static int color(char c) {
        switch (c) {
            case 'k':
                return 0xFF1B1B1F; // outline
            case 'H':
                return 0xFFFFF2B0; // white-hot highlight
            case 'Y':
                return 0xFFFFD34E; // yellow heat
            case 'O':
                return 0xFFFF8F1F; // orange heat
            case 'r':
                return 0xFFD9481C; // cooling red
            case 'd':
                return 0xFF8E2A17; // dull red underside
            case 'h':
                return 0xFFFFB15C; // warm highlight
            case 'S':
                return 0xFFE4EEF5; // steel highlight
            case 's':
                return 0xFFA9BCCB; // steel
            case 'B':
                return 0xFF6F8CA3; // blue-grey steel
            case 'b':
                return 0xFF4A6378; // steel underside
            default:
                return 0;
        }
    }

    static byte[] png() {
        BufferedImage image = new BufferedImage(16 * SCALE, 16 * SCALE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int argb = color(PIXELS[y].charAt(x));
                for (int dy = 0; dy < SCALE; dy++) {
                    for (int dx = 0; dx < SCALE; dx++) {
                        image.setRGB(x * SCALE + dx, y * SCALE + dy, argb);
                    }
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** The icon as the official launcher takes it in launcher_profiles.json. */
    static String dataUri() {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png());
    }
}
