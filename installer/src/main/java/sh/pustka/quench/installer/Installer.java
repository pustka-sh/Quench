package sh.pustka.quench.installer;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Quench's installer. {@code java -jar quench-installer.jar client} installs Quench into the
 * official Minecraft Launcher, {@code server} sets up a dedicated server folder, and {@code prism}
 * writes an instance zip for Prism Launcher. With no command it opens a window that does the same.
 */
public final class Installer {
    private Installer() {
    }

    public static void main(String[] args) {
        Bundle bundle;
        try {
            bundle = Bundle.load();
        } catch (IOException e) {
            System.err.println(e.getMessage());
            System.exit(1);
            return;
        }
        if (args.length == 0) {
            if (GraphicsEnvironment.isHeadless()) {
                System.out.print(usage(bundle));
                System.exit(2);
            }
            // Swing's Direct3D pipeline has drawn windows blank on some Windows machines; software drawing is plenty here
            System.setProperty("sun.java2d.d3d", "false");
            InstallerWindow.open(bundle);
            return;
        }
        System.exit(run(bundle, args, Log.CONSOLE));
    }

    /** Runs one command; returns the process's exit code: 0 done, 1 failed, 2 bad arguments. */
    static int run(Bundle bundle, String[] args, Log log) {
        String command = args[0];
        if (command.equals("--help") || command.equals("-h") || command.equals("help")) {
            log.info(usage(bundle).trim());
            return 0;
        }
        if (command.equals("--version")) {
            log.info("Quench installer " + bundle.quench + ", for Minecraft " + bundle.minecraft);
            return 0;
        }
        Path dir = null;
        Path out = null;
        Path serverJar = null;
        boolean profile = true;
        boolean uninstall = false;
        boolean cds = false;
        for (int i = 1; i < args.length; i++) {
            String option = args[i];
            boolean hasValue = i + 1 < args.length;
            if (option.equals("--dir") && hasValue && !command.equals("prism")) {
                dir = Paths.get(args[++i]);
            } else if (option.equals("--out") && hasValue && command.equals("prism")) {
                out = Paths.get(args[++i]);
            } else if (option.equals("--server-jar") && hasValue && command.equals("server")) {
                serverJar = Paths.get(args[++i]);
            } else if (option.equals("--mc") && hasValue) {
                String minecraft = args[++i];
                if (!minecraft.equals(bundle.minecraft)) {
                    log.info("This installer is for Minecraft " + bundle.minecraft + ", not " + minecraft
                            + ". Each Quench build patches one Minecraft version; get the installer for " + minecraft + ".");
                    return 2;
                }
            } else if (option.equals("--no-profile") && command.equals("client")) {
                profile = false;
            } else if (option.equals("--uninstall") && command.equals("client")) {
                uninstall = true;
            } else if (option.equals("--cds")) {
                cds = true;
            } else {
                log.info("Unknown option for " + command + ": " + option + "\n\n" + usage(bundle).trim());
                return 2;
            }
        }

        try {
            if (command.equals("client")) {
                ClientInstall install = new ClientInstall(bundle, dir != null ? dir : ClientInstall.defaultDirectory(), log);
                if (uninstall) {
                    install.uninstall();
                } else {
                    install.install(profile, cds);
                    log.info("Done. Open the Minecraft Launcher and play the \"" + install.profileName() + "\" installation."
                            + " If the launcher was open, restart it first.");
                }
            } else if (command.equals("server")) {
                new ServerInstall(bundle, dir != null ? dir : Paths.get(""), log, new Mojang(bundle.quench, log)).install(serverJar, cds);
            } else if (command.equals("prism")) {
                PrismExport export = new PrismExport(bundle, log);
                export.export(out != null ? out : Paths.get(export.defaultFileName()), cds);
            } else {
                log.info("Unknown command " + command + "\n\n" + usage(bundle).trim());
                return 2;
            }
            return 0;
        } catch (InstallException e) {
            log.info(e.getMessage());
            return 1;
        } catch (IOException | RuntimeException e) {
            log.info("The install failed: " + e);
            return 1;
        }
    }

    static String usage(Bundle bundle) {
        return "Quench installer " + bundle.quench + ", for Minecraft " + bundle.minecraft + "\n"
                + "\n"
                + "Usage: java -jar quench-installer.jar <command> [options]\n"
                + "\n"
                + "  client        Install Quench into the official Minecraft Launcher\n"
                + "    --dir <folder>      the launcher's folder (default: " + ClientInstall.defaultDirectory() + ")\n"
                + "    --no-profile        don't add an installation to the launcher, only the version\n"
                + "    --uninstall         take Quench out of the launcher again\n"
                + "  server        Set up a folder to run a dedicated server through Quench\n"
                + "    --dir <folder>      the server's folder (default: this folder)\n"
                + "    --server-jar <file> Mojang's server jar (default: server.jar in the folder, downloaded from Mojang if missing)\n"
                + "  prism         Write an instance zip for Prism Launcher to import\n"
                + "    --out <file>        where to write it (default: Quench-" + bundle.minecraft + ".zip here)\n"
                + "\n"
                + "  --cds                 any command: keep a class data archive, about 100 MB, for a faster start (Java then won't\n"
                + "                        start alongside a Java agent)\n"
                + "  --mc <version>        accepted by every command; must be " + bundle.minecraft + ", the version this installer is for\n"
                + "  --version, --help\n"
                + "\n"
                + "With no command, the installer opens a window.\n";
    }
}
