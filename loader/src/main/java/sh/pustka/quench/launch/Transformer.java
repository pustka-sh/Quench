package sh.pustka.quench.launch;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.util.ArrayList;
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

    byte[] transform(String className, byte[] bytes) {
        List<ClassPatch> forClass = patches.get(className);
        if (forClass == null) {
            return bytes;
        }
        try {
            List<AtomicBoolean> applied = new ArrayList<>();
            ClassTransform combined = null;
            for (ClassPatch patch : forClass) {
                AtomicBoolean hit = new AtomicBoolean();
                applied.add(hit);
                ClassTransform transform = patch.transform().apply(() -> hit.set(true));
                combined = combined == null ? transform : combined.andThen(transform);
            }
            byte[] patched = classFile.transformClass(classFile.parse(bytes), combined);

            boolean changed = false;
            for (int i = 0; i < forClass.size(); i++) {
                ClassPatch patch = forClass.get(i);
                if (applied.get(i).get()) {
                    changed = true;
                    LOGGER.info("Patched {} to {}", className, patch.description());
                } else {
                    LOGGER.warn("Couldn't patch {} to {}: the code it changes wasn't found, so this Minecraft version probably changed it",
                            className, patch.description());
                }
            }
            return changed ? patched : bytes;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to patch {}; loading it unchanged", className, e);
            return bytes;
        }
    }
}
