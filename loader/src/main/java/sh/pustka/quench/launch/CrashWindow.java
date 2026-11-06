package sh.pustka.quench.launch;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;

/**
 * The window Quench shows when the client crashes: what crashed and what to do about it, with
 * buttons to copy the full report, open the crash reports and logs folders, and switch the mod
 * off. It runs as a process of its own, started by the game as it exits, since the game's own
 * process is ending and runs headless. It needs nothing but the JDK.
 *
 * <p>Usage: {@code CrashWindow --headline <text> --report <file> --game-dir <folder>
 * [--disable <mod jar> --mod-name <name>]}
 */
public final class CrashWindow {
    private CrashWindow() {
    }

    public static void main(String[] args) {
        // Swing's Direct3D drawing left the window blank on a Windows test machine; this little
        // window draws just as well without it
        System.setProperty("sun.java2d.d3d", "false");
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            options.put(args[i], args[i + 1]);
        }
        if (GraphicsEnvironment.isHeadless() || !options.containsKey("--headline")) {
            return;
        }
        SwingUtilities.invokeLater(() -> show(options));
    }

    private static void show(Map<String, String> options) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException e) {
            // The default look works too
        }
        Path report = Path.of(options.get("--report"));
        Path gameDirectory = Path.of(options.getOrDefault("--game-dir", "."));

        JFrame frame = new JFrame("Minecraft crashed");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(18, 20, 14, 20));

        JLabel headline = new JLabel(html("<b>" + escape(options.get("--headline")) + "</b>", 460));
        headline.setFont(headline.getFont().deriveFont(headline.getFont().getSize2D() * 1.25F));
        content.add(headline, BorderLayout.NORTH);
        JLabel details = new JLabel(html("Quench worked this out from the crash report, " + escape(report.getFileName().toString())
                + " in the crash reports folder, which has the full details.", 460));
        content.add(details, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton copy = new JButton("Copy crash report");
        copy.addActionListener(event -> {
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(Files.readString(report, StandardCharsets.UTF_8)), null);
                copy.setText("Copied");
            } catch (IOException | RuntimeException e) {
                copy.setText("Couldn't copy it");
            }
        });
        buttons.add(copy);
        buttons.add(open("Open crash reports", report.toAbsolutePath().getParent()));
        buttons.add(open("Open logs", gameDirectory.resolve("logs")));

        String modJar = options.get("--disable");
        if (modJar != null) {
            String name = options.getOrDefault("--mod-name", "the mod");
            JButton disable = new JButton("Turn off " + name);
            disable.addActionListener(event -> {
                Path jar = Path.of(modJar);
                try {
                    Path off = turnOff(jar);
                    disable.setEnabled(false);
                    disable.setText(name + " is off");
                    details.setText(html(escape(name) + " won't load next time; start the game again to play without it. To turn it back on, "
                            + "rename " + escape(off.getFileName().toString()) + " in the mods folder back to " + escape(jar.getFileName().toString()) + ".", 460));
                    frame.pack();
                } catch (IOException | InterruptedException e) {
                    details.setText(html("Couldn't turn " + escape(name) + " off: " + escape(String.valueOf(e.getMessage())), 460));
                    frame.pack();
                }
            });
            buttons.add(disable);
        }
        JButton close = new JButton("Close");
        close.addActionListener(event -> frame.dispose());
        buttons.add(close);
        content.add(buttons, BorderLayout.SOUTH);

        frame.setContentPane(content);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setAlwaysOnTop(true);
        frame.setVisible(true);
        frame.toFront();
        frame.setAlwaysOnTop(false);
    }

    /**
     * Switches a mod off by renaming its jar to end in {@code .disabled}, which Quench, like
     * other launchers, doesn't load. An older disabled copy is kept, so the name gets a number.
     * The game may still be letting go of the jar as it exits, so this waits a moment for it.
     *
     * @return the jar's new name
     */
    static Path turnOff(Path jar) throws IOException, InterruptedException {
        Path off = jar.resolveSibling(jar.getFileName() + ".disabled");
        for (int number = 2; Files.exists(off); number++) {
            off = jar.resolveSibling(jar.getFileName() + ".disabled." + number);
        }
        for (int attempt = 0; ; attempt++) {
            try {
                return Files.move(jar, off);
            } catch (IOException e) {
                if (attempt == 10 || !Files.exists(jar)) {
                    throw e;
                }
                Thread.sleep(300);
            }
        }
    }

    private static JButton open(String label, Path folder) {
        JButton button = new JButton(label);
        button.setEnabled(Files.isDirectory(folder) && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN));
        button.addActionListener(event -> {
            try {
                Desktop.getDesktop().open(folder.toFile());
            } catch (IOException | RuntimeException e) {
                button.setText("Couldn't open it");
            }
        });
        return button;
    }

    private static String html(String body, int width) {
        return "<html><body style='width: " + width + "px'>" + body + "</body></html>";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
