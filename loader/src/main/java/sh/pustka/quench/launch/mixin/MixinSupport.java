package sh.pustka.quench.launch.mixin;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigSource;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import sh.pustka.quench.launch.ClassProcessor;

/** Starts Mixin for the mods that use it and hands back its transformer as a {@link ClassProcessor}. */
public final class MixinSupport {

    /** One Mixin config file, with the mod that listed it, so Mixin's errors can name the mod. */
    public record Config(String file, String modId, String modName) {
    }

    /** Where Mixin reads classes from: a class's bytes as they are in its jar, or null if there's no such class. */
    @FunctionalInterface
    public interface ClassBytes {
        byte[] read(String className) throws ClassNotFoundException, IOException;
    }

    private MixinSupport() {
    }

    /**
     * @param gameLoader where game and mod classes and Mixin configs come from
     * @param isLoaded   whether the game class loader has already defined a class
     * @param classBytes where Mixin reads the classes it needs without loading them
     * @param side       "client" or "server", which picks each config's client or server mixins
     */
    public static ClassProcessor start(ClassLoader gameLoader, Predicate<String> isLoaded, ClassBytes classBytes, String side,
            List<Config> configs) {
        QuenchMixinService.gameLoader = gameLoader;
        QuenchMixinService.isLoaded = isLoaded;
        QuenchMixinService.classBytes = classBytes;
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
