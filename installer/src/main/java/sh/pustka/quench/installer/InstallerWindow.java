package sh.pustka.quench.installer;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;

/**
 * The installer's window, for players who never open a terminal: one tab each for the official
 * launcher, a dedicated server and Prism Launcher, running the same installs as the commands.
 */
final class InstallerWindow {
    /** The width of the window's content, in pixels. */
    private static final int WIDTH = 600;

    private final Bundle bundle;
    private final JFrame frame;
    private final JTextArea output = new JTextArea(9, 60);
    private final JTabbedPane tabs = new JTabbedPane();

    private InstallerWindow(Bundle bundle) {
        this.bundle = bundle;
        this.frame = new JFrame("Quench installer " + bundle.quench);
    }

    static void open(final Bundle bundle) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (Exception e) {
                    // The default look works as well
                }
                new InstallerWindow(bundle).show();
            }
        });
    }

    private void show() {
        final JTextField launcherDir = new JTextField(ClientInstall.defaultDirectory().toString());
        final JCheckBox addProfile = new JCheckBox("Add a \"Quench " + bundle.minecraft + "\" installation to the launcher", true);
        final JCheckBox launcherCds = cdsBox();
        tabs.addTab("Minecraft Launcher", tab(
                "Installs Quench " + bundle.quench + " for Minecraft " + bundle.minecraft + " into the official Minecraft Launcher.",
                "Launcher folder", launcherDir, true, "Install", new Action() {
                    @Override
                    public void run(Log log) throws Exception {
                        ClientInstall install = new ClientInstall(bundle, Paths.get(launcherDir.getText().trim()), log);
                        install.install(addProfile.isSelected(), launcherCds.isSelected());
                        done("Quench is installed. Open the Minecraft Launcher and play the \"" + install.profileName()
                                + "\" installation. If the launcher was open, restart it first.");
                    }
                }, addProfile, launcherCds));

        final JTextField serverDir = new JTextField(besideInstaller("server").toString());
        final JCheckBox serverCds = cdsBox();
        tabs.addTab("Server", tab(
                "Sets up a folder to run a Minecraft " + bundle.minecraft + " dedicated server through Quench. It downloads the server"
                        + " from Mojang if the folder has no server.jar.",
                "Server folder", serverDir, true, "Set up", new Action() {
                    @Override
                    public void run(Log log) throws Exception {
                        new ServerInstall(bundle, Paths.get(serverDir.getText().trim()), log, new Mojang(bundle.quench, log))
                                .install(null, serverCds.isSelected());
                        done("The server folder is ready. Start it with run.bat on Windows or run.sh elsewhere.");
                    }
                }, serverCds));

        final PrismExport prism = new PrismExport(bundle, null);
        final JTextField prismZip = new JTextField(besideInstaller(prism.defaultFileName()).toString());
        final JCheckBox prismCds = cdsBox();
        tabs.addTab("Prism Launcher", tab(
                "Writes an instance zip for Prism Launcher. In Prism, choose Add Instance, then Import, and pick the file.",
                "Instance zip", prismZip, false, "Write", new Action() {
                    @Override
                    public void run(Log log) throws Exception {
                        new PrismExport(bundle, log).export(Paths.get(prismZip.getText().trim()), prismCds.isSelected());
                        done("The instance zip is written. In Prism Launcher, choose Add Instance, then Import, and pick it.");
                    }
                }, prismCds));

        output.setEditable(false);
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(output);
        // A wrapping text area asks for as much height as its text could take, so the log gets a size of its own
        scroll.setPreferredSize(new Dimension(WIDTH, 170));
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(tabs, BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);

        frame.setIconImage(Toolkit.getDefaultToolkit().createImage(QuenchIcon.png()));
        frame.setContentPane(content);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.pack();
        frame.setMinimumSize(frame.getSize());
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private interface Action {
        void run(Log log) throws Exception;
    }

    /** The class data archive's opt-in, the same on every tab; see {@link JvmFlags#cds}. */
    private static JCheckBox cdsBox() {
        JCheckBox box = new JCheckBox("Start faster with a class data archive (about 100 MB; Java won't start with a Java agent)", false);
        box.setToolTipText("Java keeps an archive of the classes it loaded and maps it in on the next start");
        return box;
    }

    private JComponent tab(String about, String fieldLabel, final JTextField field, final boolean folder, String buttonText,
                           final Action action, JCheckBox... options) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        // A fixed width, so the text wraps and the label asks for the height it really needs. Swing's HTML
        // draws a CSS pixel about 4/3 of a screen pixel wide, hence the 3/4
        panel.add(new JLabel("<html><body style='width: " + (WIDTH - 60) * 3 / 4 + "px'>" + about + "</body></html>"), c);

        c.gridy = 1;
        c.gridwidth = 1;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        panel.add(new JLabel(fieldLabel), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(field, c);
        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        JButton browse = new JButton("Browse...");
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(new File(field.getText()).getAbsoluteFile().getParentFile());
            chooser.setSelectedFile(new File(field.getText()));
            chooser.setFileSelectionMode(folder ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
            int result = folder ? chooser.showOpenDialog(frame) : chooser.showSaveDialog(frame);
            if (result == JFileChooser.APPROVE_OPTION) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        panel.add(browse, c);

        int row = 2;
        for (JCheckBox option : options) {
            c.gridx = 1;
            c.gridy = row++;
            c.gridwidth = 2;
            panel.add(option, c);
        }

        final JButton button = new JButton(buttonText);
        c.gridx = 1;
        c.gridy = row;
        c.gridwidth = 1;
        panel.add(button, c);
        button.addActionListener(e -> run(button, action));
        return panel;
    }

    /** Runs an install off the event thread, with its lines going to the window. */
    private void run(final JButton button, final Action action) {
        button.setEnabled(false);
        tabs.setEnabled(false);
        output.setText("");
        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                action.run(new Log() {
                    @Override
                    public void info(String line) {
                        publish(line);
                    }
                });
                return null;
            }

            @Override
            protected void process(List<String> lines) {
                for (String line : lines) {
                    output.append(line + "\n");
                }
            }

            @Override
            protected void done() {
                button.setEnabled(true);
                tabs.setEnabled(true);
                try {
                    get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    String message = cause instanceof InstallException ? cause.getMessage() : "The install failed: " + cause;
                    output.append(message + "\n");
                    JOptionPane.showMessageDialog(frame, message, "Quench installer", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void done(final String message) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                JOptionPane.showMessageDialog(frame, message, "Quench installer", JOptionPane.INFORMATION_MESSAGE);
            }
        });
    }

    /** A path next to the installer jar, where a double-clicked installer's files are easy to find. */
    private static Path besideInstaller(String name) {
        try {
            Path jar = Paths.get(InstallerWindow.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return jar.toAbsolutePath().getParent().resolve(name);
        } catch (Exception e) {
            return Paths.get(name).toAbsolutePath();
        }
    }
}
