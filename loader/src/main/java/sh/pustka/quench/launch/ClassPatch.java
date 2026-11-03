package sh.pustka.quench.launch;

import java.lang.classfile.ClassTransform;
import java.util.function.Function;

/**
 * A change to one vanilla class, made with the JDK's Class-File API as the class loads.
 *
 * @param className   binary name of the class to change
 * @param description what the patch does, for the log
 * @param transform   builds the transform; it must run the given callback whenever it changes
 *                    code, so a patch whose target code has moved is reported instead of
 *                    silently doing nothing
 */
record ClassPatch(String className, String description, Function<Runnable, ClassTransform> transform) {
}
