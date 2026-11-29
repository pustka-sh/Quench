package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.mojang.blaze3d.Blaze3D;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.Layout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.WarningScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a server needs, shown after the game left it for its mods: each mod with its version,
 * size and source, and the total to download. A host other than Modrinth must be ticked as
 * trusted before Download works. Mods that can't be downloaded are named, and the folder they'd
 * go in can be opened.
 */
final class JoinScreen extends WarningScreen {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private final Screen parent;
    private final JoinClient.Pending pending;
    private final ServerProfile profile;
    private final ServerProfile.Plan plan;
    private final TrustedSources trust;
    private final List<String> untrusted;
    private final boolean blocked;
    private Button go;

    private JoinScreen(Screen parent, JoinClient.Pending pending, ServerProfile profile, ServerProfile.Plan plan, TrustedSources trust,
                       List<String> untrusted, Component message, boolean blocked) {
        super(Component.literal(pending.server().name + " needs mods").withStyle(ChatFormatting.BOLD), message,
                untrusted.isEmpty() || blocked ? null : Component.literal("Trust downloads from " + String.join(" and ", untrusted)),
                Component.literal(pending.server().name + " needs mods. ").append(message));
        this.parent = parent;
        this.pending = pending;
        this.profile = profile;
        this.plan = plan;
        this.trust = trust;
        this.untrusted = untrusted;
        this.blocked = blocked;
    }

    static JoinScreen create(Screen parent, JoinClient.Pending pending, Path gameDirectory) throws IOException {
        ServerProfile profile = ServerProfile.of(gameDirectory, pending.server().ip);
        ServerProfile.Plan plan = profile.plan(pending.manifest());
        TrustedSources trust = TrustedSources.load(gameDirectory.resolve("quench").resolve(TrustedSources.FILE));
        return new JoinScreen(parent, pending, profile, plan, trust, untrusted(plan, trust), message(pending, plan), !plan.unavailable().isEmpty());
    }

    private static Component message(JoinClient.Pending pending, ServerProfile.Plan plan) {
        MutableComponent text = Component.empty();
        text.append(Component.literal(pending.reason() + ".\n\n"));
        for (Manifest.Mod mod : pending.manifest().mods()) {
            text.append(Component.literal(mod.name() + " " + mod.version()).withStyle(ChatFormatting.WHITE));
            text.append(Component.literal(": " + status(mod, plan) + "\n").withStyle(ChatFormatting.GRAY));
        }
        text.append("\n");
        if (!plan.unavailable().isEmpty()) {
            text.append(Component.literal("Quench can't download every mod, so it can't join. Ask the server's owner for the ones it can't get, "
                    + "and put them in this server's folder.").withStyle(ChatFormatting.YELLOW));
        } else if (plan.download().isEmpty()) {
            text.append("Everything is in this server's folder already. Quench restarts the game with these mods and joins.");
        } else {
            text.append("Quench puts them in a folder for this server, so your other games don't change. It checks each file "
                    + "against the server's hash and its source's, then restarts the game with them and joins.");
        }
        return text;
    }

    private static String status(Manifest.Mod mod, ServerProfile.Plan plan) {
        if (plan.present().containsKey(mod.id())) {
            return "in this server's folder";
        }
        if (mod.fromFolders()) {
            return "the server runs it from its folders, so it can't be downloaded";
        }
        return switch (mod.source()) {
            case Manifest.Modrinth modrinth -> Sizes.format(mod.size()) + " from Modrinth";
            case Manifest.Url url -> Sizes.format(mod.size()) + " from " + url.host();
            case null -> "the server names nowhere to download it";
        };
    }

    @Override
    protected Layout addFooterButtons() {
        LinearLayout footer = LinearLayout.horizontal().spacing(8);
        Component label = plan.download().isEmpty()
                ? Component.literal("Restart and join")
                : Component.literal("Download and join (" + Sizes.format(plan.downloadSize()) + ")");
        go = footer.addChild(Button.builder(label, button -> start()).width(170).build());
        footer.addChild(Button.builder(Component.literal("Open folder"), button -> openFolder()).width(90).build());
        footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).width(90).build());
        updateButton();
        return footer;
    }

    @Override
    public void tick() {
        super.tick();
        updateButton();
    }

    private void updateButton() {
        if (go != null) {
            go.active = !blocked && (untrusted.isEmpty() || (stopShowing != null && stopShowing.selected()));
        }
    }

    private void openFolder() {
        try {
            java.nio.file.Files.createDirectories(profile.mods());
        } catch (IOException e) {
            LOGGER.warn("Couldn't make {}", profile.mods(), e);
        }
        Blaze3D.openPath(profile.mods());
    }

    private void start() {
        // As the button shows it, whatever pressed it
        if (blocked || (!untrusted.isEmpty() && (stopShowing == null || !stopShowing.selected()))) {
            return;
        }
        try {
            for (String host : untrusted) {
                trust.trust(host);
                LOGGER.info("Trusting {} for mod downloads, as the player ticked it", host);
            }
        } catch (IOException e) {
            LOGGER.error("Couldn't save the trusted hosts", e);
        }
        minecraft.gui.setScreen(new JoinProgressScreen(parent, pending, profile, plan, trust));
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    /** The lines the screen shows for its mods, for tests. */
    static List<String> lines(JoinClient.Pending pending, ServerProfile.Plan plan) {
        List<String> lines = new ArrayList<>();
        for (Manifest.Mod mod : pending.manifest().mods()) {
            lines.add(mod.name() + " " + mod.version() + ": " + status(mod, plan));
        }
        return lines;
    }

    /** Hosts the plan downloads from that the player hasn't trusted. */
    static List<String> untrusted(ServerProfile.Plan plan, TrustedSources trust) {
        TreeSet<String> hosts = new TreeSet<>();
        for (Map.Entry<Manifest.Mod, Path> entry : plan.download().entrySet()) {
            if (entry.getKey().source() instanceof Manifest.Url url && !trust.trusts(url.host())) {
                hosts.add(url.host());
            }
        }
        return List.copyOf(hosts);
    }
}
