package sh.pustka.quench.impl.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.math.Quadrant;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.CuboidFace;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.CuboidModelElement;
import net.minecraft.client.resources.model.cuboid.CuboidRotation;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.cuboid.ItemTransforms;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.client.resources.model.geometry.UnbakedGeometry;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.sprite.TextureSlots;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Block models as the model cache keeps them: every model Minecraft read from the packs'
 * {@code models} folders, as parsed, so a warm launch needn't open and parse thousands of JSON
 * files. Each is rebuilt with the same constructors and builders vanilla's parser uses, so it's
 * equal to the one vanilla would make.
 *
 * <p>Two details matter beyond equality. A display transform that's the shared
 * {@link ItemTransform#NO_TRANSFORM} is told apart from an equal one written out, since vanilla
 * walks up to a model's parent only for the shared one, and a hand's transform that's the same
 * object as the other hand's stays so. A cuboid's faces stay in an {@link EnumMap}, whose order
 * is the order its quads are baked in.
 *
 * <p>Only vanilla's kinds are written: a model that isn't a {@link CuboidModel} of cuboid
 * elements, as a mod could add, leaves all the models uncached.
 */
final class CachedModels {
    private CachedModels() {
    }

    /** Whether every model is of a kind this can write. */
    static boolean encodable(Map<Identifier, UnbakedModel> models) {
        for (UnbakedModel model : models.values()) {
            if (!(model instanceof CuboidModel cuboid) || !encodable(cuboid)) {
                return false;
            }
        }
        return true;
    }

    private static boolean encodable(CuboidModel model) {
        UnbakedGeometry geometry = model.geometry();
        if (geometry != null && geometry.getClass() != UnbakedCuboidGeometry.class) {
            return false;
        }
        if (geometry != null) {
            for (CuboidModelElement element : ((UnbakedCuboidGeometry) geometry).elements()) {
                if (!(element.faces() instanceof EnumMap)) {
                    return false;
                }
                CuboidRotation rotation = element.rotation();
                if (rotation != null && (!(rotation.value() instanceof CuboidRotation.EulerXYZRotation || rotation.value() instanceof CuboidRotation.SingleAxisRotation)
                        || !new CuboidRotation(rotation.origin(), rotation.value(), rotation.rescale()).equals(rotation))) {
                    return false;
                }
            }
        }
        for (TextureSlots.SlotContents contents : model.textureSlots().values().values()) {
            if (Slots.material(contents) == null && Slots.target(contents) == null) {
                return false;
            }
        }
        return true;
    }

    /** The models' section, or null if one is of a kind this can't write. */
    static byte[] encode(Map<Identifier, UnbakedModel> models, ModelCacheFile.Strings strings) {
        if (!encodable(models)) {
            return null;
        }
        ModelCacheFile.Out out = new ModelCacheFile.Out();
        out.writeInt(models.size());
        models.forEach((id, model) -> write(out, strings, id, (CuboidModel) model));
        return out.toByteArray();
    }

    private static void write(ModelCacheFile.Out out, ModelCacheFile.Strings strings, Identifier id, CuboidModel model) {
        out.writeInt(strings.id(id.toString()));
        out.writeInt(model.parent() == null ? -1 : strings.id(model.parent().toString()));
        out.writeByte(model.ambientOcclusion() == null ? -1 : model.ambientOcclusion() ? 1 : 0);
        out.writeByte(model.guiLight() == null ? -1 : model.guiLight().ordinal());
        writeTransforms(out, model.transforms());
        Map<String, TextureSlots.SlotContents> slots = model.textureSlots().values();
        out.writeInt(slots.size());
        slots.forEach((slot, contents) -> {
            out.writeInt(strings.id(slot));
            Material material = Slots.material(contents);
            if (material != null) {
                out.writeByte(1);
                out.writeInt(strings.id(material.sprite().toString()));
                out.writeByte(material.forceTranslucent() ? 1 : 0);
            } else {
                out.writeByte(0);
                out.writeInt(strings.id(Slots.target(contents)));
            }
        });
        if (model.geometry() == null) {
            out.writeByte(0);
            return;
        }
        out.writeByte(1);
        List<CuboidModelElement> elements = ((UnbakedCuboidGeometry) model.geometry()).elements();
        out.writeInt(elements.size());
        for (CuboidModelElement element : elements) {
            writeVector(out, element.from());
            writeVector(out, element.to());
            CuboidRotation rotation = element.rotation();
            if (rotation == null) {
                out.writeByte(0);
            } else {
                out.writeByte(1);
                writeVector(out, rotation.origin());
                if (rotation.value() instanceof CuboidRotation.EulerXYZRotation euler) {
                    out.writeByte(0).writeFloat(euler.x()).writeFloat(euler.y()).writeFloat(euler.z());
                } else {
                    CuboidRotation.SingleAxisRotation axis = (CuboidRotation.SingleAxisRotation) rotation.value();
                    out.writeByte(1).writeByte(axis.axis().ordinal()).writeFloat(axis.angle());
                }
                out.writeByte(rotation.rescale() ? 1 : 0);
            }
            out.writeByte(element.shadeDirectionOverride() == null ? -1 : element.shadeDirectionOverride().ordinal());
            out.writeInt(element.lightEmission());
            out.writeInt(element.faces().size());
            element.faces().forEach((direction, face) -> {
                out.writeByte(direction.ordinal());
                out.writeByte(face.cullForDirection() == null ? -1 : face.cullForDirection().ordinal());
                out.writeInt(face.tintIndex());
                out.writeInt(strings.id(face.texture()));
                CuboidFace.UVs uvs = face.uvs();
                if (uvs == null) {
                    out.writeByte(0);
                } else {
                    out.writeByte(1).writeFloat(uvs.minU()).writeFloat(uvs.minV()).writeFloat(uvs.maxU()).writeFloat(uvs.maxV());
                }
                out.writeByte(face.rotation().ordinal());
            });
        }
    }

    /**
     * Each of the nine transforms: 0 for the shared no-transform, 1 and an index for the same
     * object as an earlier one, 2 and its values for one of its own.
     */
    private static void writeTransforms(ModelCacheFile.Out out, ItemTransforms transforms) {
        if (transforms == null) {
            out.writeByte(0);
            return;
        }
        out.writeByte(1);
        ItemTransform[] all = transforms(transforms);
        for (int i = 0; i < all.length; i++) {
            ItemTransform transform = all[i];
            int same = -1;
            for (int earlier = 0; earlier < i && same < 0; earlier++) {
                if (all[earlier] == transform) {
                    same = earlier;
                }
            }
            if (transform == ItemTransform.NO_TRANSFORM) {
                out.writeByte(0);
            } else if (same >= 0) {
                out.writeByte(1).writeByte(same);
            } else {
                out.writeByte(2);
                writeVector(out, transform.rotation());
                writeVector(out, transform.translation());
                writeVector(out, transform.scale());
            }
        }
    }

    /** The nine transforms in the record's order. */
    private static ItemTransform[] transforms(ItemTransforms transforms) {
        return new ItemTransform[] {transforms.thirdPersonLeftHand(), transforms.thirdPersonRightHand(), transforms.firstPersonLeftHand(),
                transforms.firstPersonRightHand(), transforms.head(), transforms.gui(), transforms.ground(), transforms.fixed(), transforms.fixedFromBottom()};
    }

    private static void writeVector(ModelCacheFile.Out out, Vector3fc vector) {
        out.writeFloat(vector.x()).writeFloat(vector.y()).writeFloat(vector.z());
    }

    /** The models in a section, or null if the section is empty. */
    static Map<Identifier, UnbakedModel> decode(ByteBuffer in, String[] strings) {
        if (!in.hasRemaining()) {
            return null;
        }
        Identifier[] identifiers = new Identifier[strings.length];
        int count = ModelCacheFile.count(in);
        Map<Identifier, UnbakedModel> models = new HashMap<>(count * 2);
        Direction[] directions = Direction.values();
        for (int m = 0; m < count; m++) {
            Identifier id = identifier(strings, identifiers, in.getInt());
            int parent = in.getInt();
            byte ambientOcclusion = in.get();
            byte guiLight = in.get();
            ItemTransforms transforms = readTransforms(in);
            TextureSlots.Data.Builder slots = new TextureSlots.Data.Builder();
            int slotCount = ModelCacheFile.count(in);
            for (int s = 0; s < slotCount; s++) {
                String slot = strings[in.getInt()];
                if (in.get() == 1) {
                    slots.addTexture(slot, new Material(identifier(strings, identifiers, in.getInt()), in.get() == 1));
                } else {
                    slots.addReference(slot, strings[in.getInt()]);
                }
            }
            UnbakedGeometry geometry = null;
            if (in.get() == 1) {
                int elementCount = ModelCacheFile.count(in);
                List<CuboidModelElement> elements = new ArrayList<>(elementCount);
                for (int e = 0; e < elementCount; e++) {
                    Vector3f from = readVector(in);
                    Vector3f to = readVector(in);
                    CuboidRotation rotation = null;
                    if (in.get() == 1) {
                        Vector3f origin = readVector(in);
                        CuboidRotation.RotationValue value = in.get() == 0
                                ? new CuboidRotation.EulerXYZRotation(in.getFloat(), in.getFloat(), in.getFloat())
                                : new CuboidRotation.SingleAxisRotation(Direction.Axis.values()[in.get()], in.getFloat());
                        rotation = new CuboidRotation(origin, value, in.get() == 1);
                    }
                    byte shade = in.get();
                    int lightEmission = in.getInt();
                    Map<Direction, CuboidFace> faces = new EnumMap<>(Direction.class);
                    int faceCount = ModelCacheFile.count(in);
                    for (int f = 0; f < faceCount; f++) {
                        Direction direction = directions[in.get()];
                        byte cull = in.get();
                        int tintIndex = in.getInt();
                        String texture = strings[in.getInt()];
                        CuboidFace.UVs uvs = in.get() == 1 ? new CuboidFace.UVs(in.getFloat(), in.getFloat(), in.getFloat(), in.getFloat()) : null;
                        faces.put(direction, new CuboidFace(cull < 0 ? null : directions[cull], tintIndex, texture, uvs, Quadrant.values()[in.get()]));
                    }
                    elements.add(new CuboidModelElement(from, to, faces, rotation, shade < 0 ? null : directions[shade], lightEmission));
                }
                geometry = new UnbakedCuboidGeometry(elements);
            }
            models.put(id, new CuboidModel(geometry, guiLight < 0 ? null : UnbakedModel.GuiLight.values()[guiLight],
                    ambientOcclusion < 0 ? null : ambientOcclusion == 1, transforms, slots.build(),
                    parent < 0 ? null : identifier(strings, identifiers, parent)));
        }
        return Map.copyOf(models);
    }

    private static ItemTransforms readTransforms(ByteBuffer in) {
        if (in.get() == 0) {
            return null;
        }
        ItemTransform[] all = new ItemTransform[9];
        for (int i = 0; i < all.length; i++) {
            all[i] = switch (in.get()) {
                case 0 -> ItemTransform.NO_TRANSFORM;
                case 1 -> all[in.get()];
                default -> new ItemTransform(readVector(in), readVector(in), readVector(in));
            };
        }
        return new ItemTransforms(all[0], all[1], all[2], all[3], all[4], all[5], all[6], all[7], all[8]);
    }

    private static Vector3f readVector(ByteBuffer in) {
        return new Vector3f(in.getFloat(), in.getFloat(), in.getFloat());
    }

    /** Each string parsed as an identifier once, as many models share parents and textures. */
    private static Identifier identifier(String[] strings, Identifier[] identifiers, int index) {
        Identifier identifier = identifiers[index];
        if (identifier == null) {
            identifier = Identifier.parse(strings[index]);
            identifiers[index] = identifier;
        }
        return identifier;
    }

    /**
     * Whether two models are the same as far as baking goes: equal, and with the shared
     * no-transform in the same places, which vanilla tells apart by identity.
     */
    static boolean same(UnbakedModel a, UnbakedModel b) {
        if (!a.equals(b)) {
            return false;
        }
        if (!(a instanceof CuboidModel first) || !(b instanceof CuboidModel second) || first.transforms() == null) {
            return true;
        }
        ItemTransform[] mine = transforms(first.transforms());
        ItemTransform[] theirs = transforms(second.transforms());
        for (int i = 0; i < mine.length; i++) {
            if ((mine[i] == ItemTransform.NO_TRANSFORM) != (theirs[i] == ItemTransform.NO_TRANSFORM)) {
                return false;
            }
        }
        return true;
    }

    /** {@code TextureSlots}' private records for a slot's contents, read by their 26.3 names. */
    static final class Slots {
        private static final MethodHandle MATERIAL = accessor("Value", "material", Material.class);
        private static final MethodHandle TARGET = accessor("Reference", "target", String.class);

        private static MethodHandle accessor(String record, String component, Class<?> type) {
            try {
                Class<?> owner = Class.forName(TextureSlots.class.getName() + "$" + record, false, TextureSlots.class.getClassLoader());
                return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findVirtual(owner, component, MethodType.methodType(type))
                        .asType(MethodType.methodType(Object.class, Object.class));
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        /** The slot's material, or null if it isn't a material. */
        static Material material(TextureSlots.SlotContents contents) {
            return (Material) invoke(MATERIAL, contents, "Value");
        }

        /** The slot this one refers to, or null if it isn't a reference. */
        static String target(TextureSlots.SlotContents contents) {
            return (String) invoke(TARGET, contents, "Reference");
        }

        private static Object invoke(MethodHandle accessor, TextureSlots.SlotContents contents, String record) {
            if (accessor == null || !contents.getClass().getSimpleName().equals(record)) {
                return null;
            }
            try {
                return accessor.invokeExact((Object) contents);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
