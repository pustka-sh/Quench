package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads a server's mods into its profile, one file at a time on a thread of its own, then
 * checks the profile's mods resolve and restarts the game with them. A failure is shown with
 * what went wrong, and Cancel stops between blocks of a download.
 */
final class JoinProgressScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFA0A0A0;
    private static final int RED = 0xFFFF5555;
    private final Screen parent;
    private final JoinClient.Pending pending;
    private final ServerProfile profile;
    private final ServerProfile.Plan plan;
    private final TrustedSources trust;
    private final long total;
    private final AtomicLong received = new AtomicLong();
    private volatile String status = "Starting";
    private volatile String error;
    private volatile boolean cancelled;
    private Thread worker;
    private Button button;

    JoinProgressScreen(Screen parent, JoinClient.Pending pending, ServerProfile profile, ServerProfile.Plan plan, TrustedSources trust) {
        super(Component.literal("Getting " + pending.server().name + "'s mods"));
        this.parent = parent;
        this.pending = pending;
        this.profile = profile;
        this.plan = plan;
        this.trust = trust;
        this.total = plan.downloadSize();
    }

    @Override
    protected void init() {
        button = addRenderableWidget(Button.builder(error == null ? CommonComponents.GUI_CANCEL : CommonComponents.GUI_BACK, b -> leave())
                .bounds(width / 2 - 100, height / 2 + 50, 200, 20).build());
        if (worker == null) {
            worker = Thread.ofPlatform().daemon().name("Quench mod downloads").start(this::work);
        }
    }

    private void work() {
        try {
            int index = 0;
            for (Map.Entry<Manifest.Mod, java.nio.file.Path> entry : plan.download().entrySet()) {
                Manifest.Mod mod = entry.getKey();
                index++;
                status = "Downloading " + mod.name() + " " + mod.version() + " (" + index + " of " + plan.download().size() + ")";
                LOGGER.info("Downloading {} {} for {}", mod.name(), mod.version(), pending.server().ip);
                Downloads.download(mod, trust, entry.getValue(), new Downloads.Progress() {
                    @Override
                    public void received(long bytes) {
                        received.addAndGet(bytes);
                    }

                    @Override
                    public boolean cancelled() {
                        return cancelled;
                    }
                });
            }
            if (cancelled) {
                return;
            }
            status = "Checking the mods";
            profile.finish(pending.manifest(), pending.fingerprint(), pending.server().ip, pending.server().name);
            List<String> problems = profile.check(pending.manifest());
            if (!problems.isEmpty()) {
                fail("The game can't start with this server's mods:\n" + String.join("\n", problems));
                return;
            }
            status = "Restarting the game";
            LOGGER.info("Restarting the game with server profile {} to join {}", profile.key, pending.server().ip);
            Restart.start(profile.key, pending.server().ip, minecraft.gameDirectory.toPath().resolve(".quench"));
            minecraft.execute(minecraft::stop);
        } catch (InterruptedIOException e) {
            LOGGER.info("Stopped downloading {}'s mods", pending.server().ip);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Couldn't get {}'s mods", pending.server().ip, e);
            fail(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private void fail(String message) {
        error = message;
        minecraft.execute(() -> {
            if (button != null) {
                button.setMessage(CommonComponents.GUI_BACK);
            }
        });
    }

    private void leave() {
        cancelled = true;
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractRenderState(graphics, mouseX, mouseY, a);
        int y = height / 2 - 40;
        graphics.centeredText(font, title, width / 2, y, WHITE);
        String failure = error;
        if (failure != null) {
            int line = y + 20;
            for (FormattedCharSequence text : font.split(Component.literal(failure), width - 80)) {
                graphics.centeredText(font, text, width / 2, line, RED);
                line += font.lineHeight + 2;
            }
            return;
        }
        graphics.centeredText(font, status, width / 2, y + 20, GRAY);
        if (total > 0) {
            graphics.centeredText(font, Sizes.format(received.get()) + " of " + Sizes.format(total), width / 2, y + 32, GRAY);
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
