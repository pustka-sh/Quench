package sh.pustka.quench.launch;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Applies {@link ClassPatch}es to game classes as {@link GameClassLoader} defines them. */
final class Transformer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private final Map<String, List<ClassPatch>> patches;
    private final ClassFile classFile;

    Transformer(List<ClassPatch> patches, ClassLoader gameLoader) {
        this.patches = patches.stream().collect(Collectors.groupingBy(ClassPatch::className));
        // Stack map frames are recomputed for changed methods, which needs the supertypes of
        // game classes. Read them as resources so computing frames never loads a class.
        this.classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(gameLoader)
                        .orElse(ClassHierarchyResolver.defaultResolver())
                        .cached()));
    }

    /** True if any patch targets the class, so its bytes may differ from the jar's. */
    boolean targets(String className) {
        return patches.containsKey(className);
    }

    /**
     * Applies each patch in its own pass over the previous pass's output, returning the input
     * array itself when nothing changed. Chaining the transforms
     * with {@link ClassTransform#andThen} instead silently dropped patches on different methods
     * of the same class.
     */
    byte[] transform(String className, byte[] bytes) {
        List<ClassPatch> forClass = patches.get(className);
        if (forClass == null) {
            return bytes;
        }
        byte[] result = bytes;
        for (ClassPatch patch : forClass) {
            try {
                AtomicBoolean applied = new AtomicBoolean();
                byte[] patched = classFile.transformClass(classFile.parse(result), patch.transform().apply(() -> applied.set(true)));
                if (applied.get()) {
                    result = patched;
                    LOGGER.info("Patched {} to {}", className, patch.description());
                } else {
                    LOGGER.warn("Couldn't patch {} to {}: the code it changes wasn't found, so this Minecraft version probably changed it",
                            className, patch.description());
                }
            } catch (RuntimeException e) {
                // Skip only this patch; the class still gets the others
                LOGGER.error("Failed to patch {} to {}; skipping that patch", className, patch.description(), e);
            }
        }
        return result;
    }
}
