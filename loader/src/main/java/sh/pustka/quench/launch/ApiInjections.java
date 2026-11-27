package sh.pustka.quench.launch;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.Interfaces;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.Set;

/**
 * The version adapter's patches: Minecraft's classes implement the API's interfaces, so a mod's
 * {@code QBlockState} is Minecraft's {@code BlockState} itself, with nothing wrapped or allocated.
 * The interfaces' default methods call {@code sh.pustka.quench.impl.adapter}, which is compiled
 * against this Minecraft version. When Mojang renames or reshapes something, only the adapter and
 * this list change, and mods that use only the API keep working without a rebuild.
 *
 * <p>Adding an interface changes nothing vanilla does: no vanilla code knows Quench's interfaces.
 */
final class ApiInjections {
    /**
     * Each Minecraft class, by binary name, and the API interface it implements. Subclasses inherit them.
     * The patches come in this order on every launch. {@code Map.copyOf} would iterate in an order
     * that changes from one JVM to the next.
     */
    static final SequencedMap<String, String> INTERFACES;

    static {
        SequencedMap<String, String> interfaces = new LinkedHashMap<>();
        interfaces.put("net.minecraft.resources.Identifier", "sh.pustka.quench.api.QId");
        interfaces.put("net.minecraft.tags.TagKey", "sh.pustka.quench.api.QTag");
        interfaces.put("net.minecraft.core.BlockPos", "sh.pustka.quench.api.world.QPos");
        interfaces.put("net.minecraft.core.BlockPos$MutableBlockPos", "sh.pustka.quench.api.world.QMutablePos");
        interfaces.put("net.minecraft.world.level.Level", "sh.pustka.quench.api.world.QWorld");
        interfaces.put("net.minecraft.server.level.ServerLevel", "sh.pustka.quench.api.world.QServerWorld");
        interfaces.put("net.minecraft.world.level.block.Block", "sh.pustka.quench.api.block.QBlock");
        interfaces.put("net.minecraft.world.level.block.state.BlockState", "sh.pustka.quench.api.block.QBlockState");
        interfaces.put("net.minecraft.world.item.Item", "sh.pustka.quench.api.item.QItem");
        interfaces.put("net.minecraft.world.item.ItemStack", "sh.pustka.quench.api.item.QItemStack");
        interfaces.put("net.minecraft.world.entity.Entity", "sh.pustka.quench.api.entity.QEntity");
        interfaces.put("net.minecraft.world.entity.LivingEntity", "sh.pustka.quench.api.entity.QLivingEntity");
        interfaces.put("net.minecraft.world.entity.player.Player", "sh.pustka.quench.api.entity.QPlayer");
        interfaces.put("net.minecraft.server.MinecraftServer", "sh.pustka.quench.api.server.QServer");
        interfaces.put("net.minecraft.client.Minecraft", "sh.pustka.quench.api.client.QClient");
        INTERFACES = Collections.unmodifiableSequencedMap(interfaces);
    }

    /**
     * API methods that a Minecraft class, or one of its superclasses, also has with the same name and
     * descriptor. Minecraft's method then runs instead of the API's default, so each one here does
     * exactly what the API documents; {@code ApiClashTest} fails on any clash not listed, and on any
     * listed one that's gone, so every new Minecraft version is checked.
     *
     * <p>Each entry is {@code <vanilla class> <method><descriptor>}.
     */
    static final Set<String> SAME_MEANING = Set.of(
            "net.minecraft.world.level.block.state.BlockState isAir()Z",
            "net.minecraft.world.item.ItemStack count()I",
            "net.minecraft.world.item.ItemStack setCount(I)V",
            "net.minecraft.world.item.ItemStack isEmpty()Z",
            "net.minecraft.world.level.Level players()Ljava/util/List;",
            "net.minecraft.server.level.ServerLevel players()Ljava/util/List;",
            "net.minecraft.world.entity.Entity isAlive()Z",
            "net.minecraft.world.entity.LivingEntity isAlive()Z",
            "net.minecraft.world.entity.player.Player isAlive()Z",
            "net.minecraft.world.entity.player.Player isCreative()Z",
            "net.minecraft.world.entity.player.Player isSpectator()Z",
            "net.minecraft.server.MinecraftServer execute(Ljava/lang/Runnable;)V");

    private ApiInjections() {
    }

    static List<ClassPatch> patches() {
        List<ClassPatch> patches = new ArrayList<>();
        INTERFACES.forEach((className, api) -> patches.add(inject(className, api)));
        return List.copyOf(patches);
    }

    private static ClassPatch inject(String className, String api) {
        ClassDesc desc = ClassDesc.of(api);
        return new ClassPatch(className, "implement Quench's " + api.substring(api.lastIndexOf('.') + 1),
                applied -> new ClassTransform() {
                    private boolean added;

                    @Override
                    public void accept(ClassBuilder builder, ClassElement element) {
                        if (element instanceof Interfaces interfaces) {
                            List<ClassEntry> all = new ArrayList<>(interfaces.interfaces());
                            all.add(builder.constantPool().classEntry(desc));
                            builder.withInterfaces(all);
                            added = true;
                            applied.run();
                        } else {
                            builder.with(element);
                        }
                    }

                    @Override
                    public void atEnd(ClassBuilder builder) {
                        if (!added) {
                            builder.withInterfaceSymbols(desc);
                            applied.run();
                        }
                    }
                });
    }
}
