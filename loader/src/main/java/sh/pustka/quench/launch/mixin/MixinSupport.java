package sh.pustka.quench.launch.mixin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigSource;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import sh.pustka.quench.launch.ClassProcessor;
import sh.pustka.quench.launch.GameAccess;

/** Starts Mixin for the mods that use it and hands back its transformer as a {@link ClassProcessor}. */
public final class MixinSupport {

    /**
     * One Mixin config file, with the mod that listed it, so Mixin's errors can name the mod.
     *
     * @param paths the mod's jar, or its folders, where the config is read from
     */
    public record Config(String file, String modId, String modName, List<Path> paths) {
    }

    private MixinSupport() {
    }

    /**
     * @param gameLoader where game and mod classes and other resources come from
     * @param game       the game class loader's reads that don't load classes, which Mixin's
     *                   service uses for the classes and configs it reads
     * @param side       "client" or "server", which picks each config's client or server mixins
     */
    public static ClassProcessor start(ClassLoader gameLoader, GameAccess game, String side, List<Config> configs) {
        Map<String, List<Path>> configPaths = new HashMap<>();
        for (Config config : configs) {
            configPaths.putIfAbsent(config.file(), config.paths());
        }
        QuenchMixinService.gameLoader = gameLoader;
        QuenchMixinService.game = game;
        QuenchMixinService.configs = Map.copyOf(configPaths);
        QuenchMixinService.side = side.equals("client") ? "CLIENT" : "SERVER";

        MixinBootstrap.init();
        Map<String, String> modIds = new HashMap<>();
        for (Config config : configs) {
            modIds.put(config.file(), config.modId());
            Mixins.addConfiguration(config.file(), new IMixinConfigSource() {
                @Override
                public String getId() {
                    return config.modId();
                }

                @Override
                public String getDescription() {
                    return config.modName();
                }
            });
        }
        // As Fabric Loader does: Fabric's Mixin then puts the mod's id in the name of each method
        // it injects, such as handler$zza000$examplemod$onInit, so a stack trace says whose it is
        for (org.spongepowered.asm.mixin.transformer.Config added : Mixins.getConfigs()) {
            String modId = modIds.get(added.getName());
            if (modId != null) {
                added.getConfig().decorate(FabricUtil.KEY_MOD_ID, modId);
            }
        }
        // Mixin only selects and prepares configs once it reaches the DEFAULT phase, and has no
        // public way to get there outside its own launchers; Fabric moves it along the same way
        gotoPhase(MixinEnvironment.Phase.INIT);
        gotoPhase(MixinEnvironment.Phase.DEFAULT);

        IMixinTransformer transformer = QuenchMixinService.transformer;
        if (transformer == null) {
            throw new IllegalStateException("Mixin started without handing Quench its transformer");
        }
        return new ClassProcessor() {
            @Override
            public byte[] process(String className, byte[] bytes) {
                byte[] result = transformer.transformClassBytes(className, className, bytes);
                return result != null ? result : bytes;
            }

            @Override
            public byte[] generate(String className) {
                return transformer.generateClass(MixinEnvironment.getCurrentEnvironment(), className);
            }
        };
    }

    /**
     * Has Mixin read a changed Mixin class again, for hot reload. Mixin applies the new version
     * from then on, so the classes it targets have to be made anew to get it.
     *
     * @param className the Mixin class's name, such as {@code com.example.mixin.TitleScreenMixin}
     * @return the classes the Mixin targets, or nothing if Mixin doesn't know the class
     */
    public static List<String> reload(String className, byte[] bytes) {
        IMixinTransformer transformer = QuenchMixinService.transformer;
        if (transformer == null) {
            throw new IllegalStateException("Mixin isn't running");
        }
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return transformer.reload(className, node);
    }

    private static void gotoPhase(MixinEnvironment.Phase phase) {
        try {
            Method gotoPhase = MixinEnvironment.class.getDeclaredMethod("gotoPhase", MixinEnvironment.Phase.class);
            gotoPhase.setAccessible(true);
            gotoPhase.invoke(null, phase);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Mixin failed moving to its " + phase + " phase", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("This Mixin version can't be started by Quench: no MixinEnvironment.gotoPhase", e);
        }
    }
}
