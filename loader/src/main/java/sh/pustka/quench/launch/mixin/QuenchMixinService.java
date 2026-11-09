package sh.pustka.quench.launch.mixin;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.platform.container.ContainerHandleURI;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.service.IAdviceProvider;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.IClassProvider;
import org.spongepowered.asm.service.IClassTracker;
import org.spongepowered.asm.service.IFeatureValidator;
import org.spongepowered.asm.service.IMixinAuditTrail;
import org.spongepowered.asm.service.IMixinInternal;
import org.spongepowered.asm.service.IMixinService;
import org.spongepowered.asm.service.ITransformer;
import org.spongepowered.asm.service.ITransformerProvider;
import org.spongepowered.asm.util.ReEntranceLock;

import sh.pustka.quench.launch.GameAccess;

/**
 * Connects Mixin to Quench: where class bytes and resources come from (the game class loader),
 * which side is running, and where Mixin hands over its transformer. Mixin finds this class
 * through {@code META-INF/services}, so it needs a public no-argument constructor; the launch
 * code fills in the static fields before Mixin starts.
 */
public final class QuenchMixinService implements IMixinService, IClassProvider, IClassBytecodeProvider, ITransformerProvider, IClassTracker {
    static volatile ClassLoader gameLoader;
    static volatile GameAccess game;
    /** Each Mixin config a mod listed, with that mod's jar or folders. */
    static volatile Map<String, List<Path>> configs = Map.of();
    static volatile String side = "CLIENT";
    static volatile IMixinTransformer transformer;

    private final ReEntranceLock lock = new ReEntranceLock(1);
    private final Map<String, ILogger> loggers = new ConcurrentHashMap<>();
    /** Resources the game doesn't have. Its jars don't change while it runs, so they're looked for once. */
    private final Set<String> missing = ConcurrentHashMap.newKeySet();

    @Override
    public String getName() {
        return "Quench";
    }

    @Override
    public boolean isValid() {
        return true;
    }

    @Override
    public void prepare() {
    }

    @Override
    public MixinEnvironment.Phase getInitialPhase() {
        return MixinEnvironment.Phase.PREINIT;
    }

    /** Mixin offers its transformer factory here while it starts. */
    @Override
    public void offer(IMixinInternal internal) {
        if (internal instanceof IMixinTransformerFactory factory) {
            transformer = factory.createTransformer();
        }
    }

    @Override
    public void init() {
    }

    @Override
    public void beginPhase() {
    }

    @Override
    public void checkEnv(Object bootSource) {
    }

    @Override
    public ReEntranceLock getReEntranceLock() {
        return lock;
    }

    @Override
    public IClassProvider getClassProvider() {
        return this;
    }

    @Override
    public IClassBytecodeProvider getBytecodeProvider() {
        return this;
    }

    @Override
    public ITransformerProvider getTransformerProvider() {
        return this;
    }

    @Override
    public IClassTracker getClassTracker() {
        return this;
    }

    @Override
    public IMixinAuditTrail getAuditTrail() {
        return null;
    }

    @Override
    public IFeatureValidator getFeatureValidator() {
        return IFeatureValidator.ALLOW_ALL;
    }

    /** Advice added to the error when a Mixin needs a newer Java level than Quench allows. */
    @Override
    public IAdviceProvider getAdviceProvider() {
        return (classVersion, feature) -> "This Quench's Mixin supports class files up to Java 25; "
                + "the mod was built for a newer Java than Quench can run Mixins for";
    }

    @Override
    public Collection<String> getPlatformAgents() {
        return List.of("org.spongepowered.asm.launch.platform.MixinPlatformAgentDefault");
    }

    @Override
    public IContainerHandle getPrimaryContainer() {
        try {
            return new ContainerHandleURI(QuenchMixinService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Quench's own location isn't a valid URI", e);
        }
    }

    @Override
    public Collection<IContainerHandle> getMixinContainers() {
        // Quench adds every mod's config itself, so there are no containers to scan
        return List.of();
    }

    /**
     * A mod's own config comes from that mod's jar, without searching the class path for it.
     * Anything else is looked up as usual, and only once if it's missing: Mixin asks for the
     * default refmap, {@code mixin.refmap.json}, once for every config that doesn't name one.
     */
    @Override
    public InputStream getResourceAsStream(String name) {
        for (Path path : configs.getOrDefault(name, List.of())) {
            try {
                InputStream in = game.open(path, name);
                if (in != null) {
                    return in;
                }
            } catch (IOException e) {
                // Look for it the usual way, below
            }
        }
        if (missing.contains(name)) {
            return null;
        }
        InputStream in = gameLoader.getResourceAsStream(name);
        if (in == null) {
            missing.add(name);
        }
        return in;
    }

    @Override
    public String getSideName() {
        return side;
    }

    @Override
    public MixinEnvironment.CompatibilityLevel getMinCompatibilityLevel() {
        return MixinEnvironment.CompatibilityLevel.JAVA_8;
    }

    @Override
    public MixinEnvironment.CompatibilityLevel getMaxCompatibilityLevel() {
        return MixinEnvironment.CompatibilityLevel.JAVA_25;
    }

    @Override
    public ILogger getLogger(String name) {
        return loggers.computeIfAbsent(name, MixinLogger::new);
    }

    // IClassProvider

    /** Deprecated in Mixin and not used by it, but still part of the interface. */
    @Deprecated
    @Override
    public URL[] getClassPath() {
        return new URL[0];
    }

    @Override
    public Class<?> findClass(String name) throws ClassNotFoundException {
        return gameLoader.loadClass(name);
    }

    @Override
    public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, gameLoader);
    }

    /** Agent classes live with Quench's launch code, outside the game class loader. */
    @Override
    public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, QuenchMixinService.class.getClassLoader());
    }

    // IClassBytecodeProvider: the class as it is in its jar, before Quench's patches or any Mixin,
    // which the transform cache can serve without opening the jar

    @Override
    public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException {
        return getClassNode(name, true, 0);
    }

    @Override
    public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException, IOException {
        return getClassNode(name, runTransformers, 0);
    }

    @Override
    public ClassNode getClassNode(String name, boolean runTransformers, int readerFlags) throws ClassNotFoundException, IOException {
        byte[] bytes = game.originalBytes(name.replace('/', '.'));
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, readerFlags);
        return node;
    }

    // ITransformerProvider: Quench has no other transformer system for Mixin to cooperate with

    @Override
    public Collection<ITransformer> getTransformers() {
        return List.of();
    }

    @Override
    public Collection<ITransformer> getDelegatedTransformers() {
        return List.of();
    }

    @Override
    public void addTransformerExclusion(String name) {
    }

    // IClassTracker

    @Override
    public void registerInvalidClass(String className) {
    }

    @Override
    public boolean isClassLoaded(String className) {
        return game.hasLoaded(className);
    }

    @Override
    public String getClassRestrictions(String className) {
        return "";
    }
}
