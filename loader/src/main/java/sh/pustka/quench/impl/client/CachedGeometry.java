package sh.pustka.quench.impl.client;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

import com.mojang.blaze3d.platform.Transparency;
import com.mojang.math.OctahedralGroup;
import net.minecraft.client.renderer.block.dispatch.BlockModelRotation;
import net.minecraft.client.renderer.block.dispatch.ModelState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Baked geometry as the model cache keeps it: the quads vanilla baked for each block model in
 * each rotation, keyed the way vanilla keys its own bakes (by model and rotation), and the quads
 * of each layer of a generated item model, keyed the way vanilla shares them between items (by
 * sprite, rotation and layer).
 *
 * <p>Quads are written as indexes into three tables: sprites, with where each sat in its atlas;
 * corner positions; and material infos. A warm launch makes each position and material info
 * once, through the bake's own interner, so quads share them as vanilla's do, and rebuilds each
 * collection through {@link QuadCollection.Builder}, in the order vanilla added its quads. For a
 * generated item layer that's the order of the launch that cached it: vanilla collects a layer's
 * side faces in a hash set whose order changes every launch ({@link #sameInAnyOrder}).
 *
 * <p>The texture coordinates in a quad depend on where its sprite sits in the atlas, so geometry
 * is only used when every sprite the tables list is in the same atlas at the same place. Geometry
 * that uses the missing texture isn't cached, so vanilla reports the missing texture every launch.
 */
final class CachedGeometry {
    /** One block model's geometry in one rotation, the model by its name. */
    record GeometryKey(String model, int state) {
    }

    /** One layer of generated item geometry: its sprite, rotation and layer index. */
    record LayerKey(String atlas, String sprite, boolean forceTranslucent, int state, int layer) {
    }

    /** The order {@link QuadCollection.Builder} lays out culled faces in, after the unculled ones. */
    private static final Direction[] CULLED = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN};
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int QUAD_BYTES = 4 * Integer.BYTES + 4 * Long.BYTES + 1 + Integer.BYTES;
    /** Vanilla's rotations, each with and without UV lock, numbered by orientation. */
    private static final ModelState[] STATES;
    private static final Map<ModelState, Integer> STATE_INDEXES = new IdentityHashMap<>();

    static {
        OctahedralGroup[] groups = OctahedralGroup.values();
        STATES = new ModelState[groups.length * 2];
        for (int i = 0; i < groups.length; i++) {
            BlockModelRotation rotation = BlockModelRotation.get(groups[i]);
            STATES[i * 2] = rotation;
            STATES[i * 2 + 1] = rotation.withUvLock();
            STATE_INDEXES.put(STATES[i * 2], i * 2);
            STATE_INDEXES.put(STATES[i * 2 + 1], i * 2 + 1);
        }
    }

    private CachedGeometry() {
    }

    /** The rotation's number, or -1 if it isn't one of vanilla's, which leaves its geometry uncached. */
    static int stateIndex(ModelState state) {
        Integer index = STATE_INDEXES.get(state);
        return index == null ? -1 : index;
    }

    /** The key for a generated item layer, or null if it can't be cached. */
    static LayerKey layerKey(Material.Baked material, ModelState state, int layer) {
        int stateIndex = stateIndex(state);
        TextureAtlasSprite sprite = material.sprite();
        if (stateIndex < 0 || isMissing(sprite)) {
            return null;
        }
        return new LayerKey(sprite.atlasLocation().toString(), sprite.contents().name().toString(), material.forceTranslucent(), stateIndex, layer);
    }

    private static boolean isMissing(TextureAtlasSprite sprite) {
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
    }

    /**
     * Whether quads can be cached: none uses the missing texture, and each one's material info can
     * be made again from its sprite and layer, as vanilla made it.
     */
    static boolean encodable(QuadCollection quads) {
        for (BakedQuad quad : quads.getAll()) {
            BakedQuad.MaterialInfo info = quad.materialInfo();
            if (isMissing(info.sprite())
                    || !info.equals(materialInfo(info.sprite(), info.layer(), info.tintIndex(), info.shadeDirectionOverride(), info.lightEmission()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * A material info as vanilla makes one. It depends on the transparency vanilla worked out only
     * through the section layer that picks, and whether that's translucent, so one transparency
     * for each layer gives the same info.
     */
    private static BakedQuad.MaterialInfo materialInfo(TextureAtlasSprite sprite, ChunkSectionLayer layer, int tintIndex, Direction shade, int lightEmission) {
        Transparency transparency;
        switch (layer) {
            case SOLID -> transparency = Transparency.NONE;
            case CUTOUT -> transparency = Transparency.TRANSPARENT;
            case TRANSLUCENT -> transparency = Transparency.TRANSLUCENT;
            default -> {
                return null;
            }
        }
        return BakedQuad.MaterialInfo.of(new Material.Baked(sprite, false), transparency, tintIndex, shade, lightEmission);
    }

    /** Whether two collections hold equal quads, in the same lists and order. */
    static boolean same(QuadCollection a, QuadCollection b) {
        if (!a.getAll().equals(b.getAll()) || !a.getQuads(null).equals(b.getQuads(null))) {
            return false;
        }
        for (Direction direction : CULLED) {
            if (!a.getQuads(direction).equals(b.getQuads(direction))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether two collections hold equal quads in the same lists, in any order. Vanilla bakes a
     * generated item layer's side faces in a different order every launch, since it collects them
     * in a hash set of records that hash an enum by identity, so that's all a cached layer can
     * match.
     */
    static boolean sameInAnyOrder(QuadCollection a, QuadCollection b) {
        if (!sameQuads(a.getQuads(null), b.getQuads(null))) {
            return false;
        }
        for (Direction direction : CULLED) {
            if (!sameQuads(a.getQuads(direction), b.getQuads(direction))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameQuads(List<BakedQuad> a, List<BakedQuad> b) {
        if (a.size() != b.size()) {
            return false;
        }
        Map<BakedQuad, Integer> counts = new HashMap<>();
        a.forEach(quad -> counts.merge(quad, 1, Integer::sum));
        for (BakedQuad quad : b) {
            Integer count = counts.get(quad);
            if (count == null) {
                return false;
            }
            if (count == 1) {
                counts.remove(quad);
            } else {
                counts.put(quad, count - 1);
            }
        }
        return counts.isEmpty();
    }

    /** Writes quads, and the tables they point into, for one file. */
    static final class Encoder {
        private final ModelCacheFile.Strings strings;
        private final Map<TextureAtlasSprite, Integer> sprites = new IdentityHashMap<>();
        private final ModelCacheFile.Out spriteRows = new ModelCacheFile.Out();
        private final Map<Vector3fc, Integer> vectors = new HashMap<>();
        private final ModelCacheFile.Out vectorRows = new ModelCacheFile.Out();
        private final Map<BakedQuad.MaterialInfo, Integer> infos = new HashMap<>();
        private final ModelCacheFile.Out infoRows = new ModelCacheFile.Out();
        private int written;

        Encoder(ModelCacheFile.Strings strings) {
            this.strings = strings;
        }

        /** How many collections were written; ones that can't be cached are left out. */
        int written() {
            return written;
        }

        byte[] geometry(Map<GeometryKey, QuadCollection> geometry) {
            List<Map.Entry<GeometryKey, QuadCollection>> entries = new ArrayList<>(geometry.entrySet());
            entries.sort(Map.Entry.comparingByKey(Comparator.comparing(GeometryKey::model).thenComparingInt(GeometryKey::state)));
            ModelCacheFile.Out out = new ModelCacheFile.Out();
            int count = 0;
            for (Map.Entry<GeometryKey, QuadCollection> entry : entries) {
                if (encodable(entry.getValue())) {
                    out.writeInt(strings.id(entry.getKey().model())).writeByte(entry.getKey().state());
                    quads(out, entry.getValue());
                    count++;
                }
            }
            written += count;
            return counted(count, out);
        }

        byte[] layers(Map<LayerKey, QuadCollection> layers) {
            List<Map.Entry<LayerKey, QuadCollection>> entries = new ArrayList<>(layers.entrySet());
            entries.sort(Map.Entry.comparingByKey(Comparator.comparing(LayerKey::atlas).thenComparing(LayerKey::sprite)
                    .thenComparing(LayerKey::forceTranslucent).thenComparingInt(LayerKey::state).thenComparingInt(LayerKey::layer)));
            ModelCacheFile.Out out = new ModelCacheFile.Out();
            int count = 0;
            for (Map.Entry<LayerKey, QuadCollection> entry : entries) {
                if (encodable(entry.getValue())) {
                    LayerKey key = entry.getKey();
                    out.writeInt(strings.id(key.atlas())).writeInt(strings.id(key.sprite())).writeByte(key.forceTranslucent() ? 1 : 0)
                            .writeByte(key.state()).writeInt(key.layer());
                    quads(out, entry.getValue());
                    count++;
                }
            }
            written += count;
            return counted(count, out);
        }

        /** The tables, once every collection is written. */
        byte[] tables() {
            return join(join(counted(sprites.size(), spriteRows), counted(vectors.size(), vectorRows)), counted(infos.size(), infoRows));
        }

        private void quads(ModelCacheFile.Out out, QuadCollection quads) {
            list(out, quads.getQuads(null));
            for (Direction direction : CULLED) {
                list(out, quads.getQuads(direction));
            }
        }

        private void list(ModelCacheFile.Out out, List<BakedQuad> quads) {
            out.writeInt(quads.size());
            for (BakedQuad quad : quads) {
                for (int corner = 0; corner < 4; corner++) {
                    out.writeInt(vector(quad.position(corner)));
                }
                for (int corner = 0; corner < 4; corner++) {
                    out.writeLong(quad.packedUV(corner));
                }
                out.writeByte(quad.direction().ordinal());
                out.writeInt(info(quad.materialInfo()));
            }
        }

        private int vector(Vector3fc position) {
            Vector3f key = new Vector3f(position);
            Integer index = vectors.get(key);
            if (index == null) {
                index = vectors.size();
                vectors.put(key, index);
                vectorRows.writeFloat(key.x()).writeFloat(key.y()).writeFloat(key.z());
            }
            return index;
        }

        private int info(BakedQuad.MaterialInfo info) {
            Integer index = infos.get(info);
            if (index == null) {
                index = infos.size();
                infos.put(info, index);
                infoRows.writeInt(sprite(info.sprite())).writeByte(info.layer().ordinal()).writeInt(info.tintIndex())
                        .writeByte(info.shadeDirectionOverride() == null ? -1 : info.shadeDirectionOverride().ordinal()).writeInt(info.lightEmission());
            }
            return index;
        }

        private int sprite(TextureAtlasSprite sprite) {
            Integer index = sprites.get(sprite);
            if (index == null) {
                index = sprites.size();
                sprites.put(sprite, index);
                spriteRows.writeInt(strings.id(sprite.atlasLocation().toString())).writeInt(strings.id(sprite.contents().name().toString()))
                        .writeFloat(sprite.getU0()).writeFloat(sprite.getU1()).writeFloat(sprite.getV0()).writeFloat(sprite.getV1());
            }
            return index;
        }

        private static byte[] counted(int count, ModelCacheFile.Out rows) {
            return join(new ModelCacheFile.Out().writeInt(count).toByteArray(), rows.toByteArray());
        }

        private static byte[] join(byte[] first, byte[] second) {
            byte[] both = new byte[first.length + second.length];
            System.arraycopy(first, 0, both, 0, first.length);
            System.arraycopy(second, 0, both, first.length, second.length);
            return both;
        }
    }

    /** The tables a file's quads point into. */
    record Tables(String[] spriteAtlases, String[] spriteNames, float[] spriteBounds, float[] vectors,
                  int[] infoSprites, byte[] infoLayers, int[] infoTints, byte[] infoShades, int[] infoLights) {
        int infoCount() {
            return infoSprites.length;
        }
    }

    /** The tables in a section, or null if the section is empty. */
    static Tables readTables(ByteBuffer in, String[] strings) {
        if (!in.hasRemaining()) {
            return null;
        }
        int spriteCount = ModelCacheFile.count(in);
        String[] atlases = new String[spriteCount];
        String[] names = new String[spriteCount];
        float[] bounds = new float[spriteCount * 4];
        for (int i = 0; i < spriteCount; i++) {
            atlases[i] = strings[in.getInt()];
            names[i] = strings[in.getInt()];
            for (int b = 0; b < 4; b++) {
                bounds[i * 4 + b] = in.getFloat();
            }
        }
        int vectorCount = ModelCacheFile.count(in);
        float[] vectors = new float[vectorCount * 3];
        for (int i = 0; i < vectors.length; i++) {
            vectors[i] = in.getFloat();
        }
        int infoCount = ModelCacheFile.count(in);
        int[] infoSprites = new int[infoCount];
        byte[] infoLayers = new byte[infoCount];
        int[] infoTints = new int[infoCount];
        byte[] infoShades = new byte[infoCount];
        int[] infoLights = new int[infoCount];
        for (int i = 0; i < infoCount; i++) {
            infoSprites[i] = in.getInt();
            infoLayers[i] = in.get();
            infoTints[i] = in.getInt();
            infoShades[i] = in.get();
            infoLights[i] = in.getInt();
            if (infoSprites[i] < 0 || infoSprites[i] >= spriteCount) {
                throw new IllegalStateException("Material info " + i + " points at sprite " + infoSprites[i] + " of " + spriteCount);
            }
        }
        return new Tables(atlases, names, bounds, vectors, infoSprites, infoLayers, infoTints, infoShades, infoLights);
    }

    /** Where each block model's geometry starts in its section. */
    static Map<GeometryKey, Integer> readGeometryIndex(ByteBuffer in, String[] strings) {
        if (!in.hasRemaining()) {
            return Map.of();
        }
        int count = ModelCacheFile.count(in);
        Map<GeometryKey, Integer> index = new HashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            GeometryKey key = new GeometryKey(strings[in.getInt()], in.get());
            index.put(key, in.position());
            skipQuads(in);
        }
        return index;
    }

    /** Where each generated item layer's geometry starts in its section. */
    static Map<LayerKey, Integer> readLayerIndex(ByteBuffer in, String[] strings) {
        if (!in.hasRemaining()) {
            return Map.of();
        }
        int count = ModelCacheFile.count(in);
        Map<LayerKey, Integer> index = new HashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            LayerKey key = new LayerKey(strings[in.getInt()], strings[in.getInt()], in.get() == 1, in.get(), in.getInt());
            index.put(key, in.position());
            skipQuads(in);
        }
        return index;
    }

    private static void skipQuads(ByteBuffer in) {
        for (int list = 0; list <= CULLED.length; list++) {
            int count = ModelCacheFile.count(in);
            in.position(Math.addExact(in.position(), Math.multiplyExact(count, QUAD_BYTES)));
        }
    }

    /**
     * The tables' sprites in this reload's atlases, found the way vanilla's material baker finds
     * them, or null if any isn't there, or isn't where it was, with why.
     */
    static Resolved resolve(Tables tables, SpriteLoader.Preparations blocks, SpriteLoader.Preparations items, StringBuilder why) {
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[tables.spriteNames().length];
        for (int i = 0; i < sprites.length; i++) {
            Identifier name = Identifier.parse(tables.spriteNames()[i]);
            TextureAtlasSprite sprite = items.getSprite(name);
            if (sprite == null) {
                sprite = blocks.getSprite(name);
            }
            float[] bounds = tables.spriteBounds();
            if (sprite == null || !sprite.atlasLocation().toString().equals(tables.spriteAtlases()[i])
                    || Float.floatToIntBits(sprite.getU0()) != Float.floatToIntBits(bounds[i * 4])
                    || Float.floatToIntBits(sprite.getU1()) != Float.floatToIntBits(bounds[i * 4 + 1])
                    || Float.floatToIntBits(sprite.getV0()) != Float.floatToIntBits(bounds[i * 4 + 2])
                    || Float.floatToIntBits(sprite.getV1()) != Float.floatToIntBits(bounds[i * 4 + 3])) {
                why.append(name).append(sprite == null ? " is gone" : " moved in its atlas");
                return null;
            }
            sprites[i] = sprite;
        }
        return new Resolved(tables, sprites);
    }

    /**
     * A file's tables with their sprites found, and the positions and material infos made from
     * them as quads first need them, through the bake's interner.
     */
    static final class Resolved {
        private final Tables tables;
        private final TextureAtlasSprite[] sprites;
        private final AtomicReferenceArray<Vector3fc> vectors;
        private final AtomicReferenceArray<BakedQuad.MaterialInfo> infos;
        /** The interner the shared positions and infos came from; the first bake's. */
        private volatile ModelBaker.Interner interner;

        private Resolved(Tables tables, TextureAtlasSprite[] sprites) {
            this.tables = tables;
            this.sprites = sprites;
            this.vectors = new AtomicReferenceArray<>(tables.vectors().length / 3);
            this.infos = new AtomicReferenceArray<>(tables.infoCount());
        }

        /** Whether this interner is the one the shared positions and infos belong to. */
        private boolean shares(ModelBaker.Interner baker) {
            ModelBaker.Interner bound = interner;
            if (bound == null) {
                synchronized (this) {
                    if (interner == null) {
                        interner = baker;
                    }
                    bound = interner;
                }
            }
            return bound == baker;
        }

        private Vector3fc vector(int index, ModelBaker.Interner interner, boolean shared) {
            Vector3fc vector = shared ? vectors.get(index) : null;
            if (vector == null) {
                float[] all = tables.vectors();
                vector = interner.vector(new Vector3f(all[index * 3], all[index * 3 + 1], all[index * 3 + 2]));
                if (shared) {
                    vectors.set(index, vector);
                }
            }
            return vector;
        }

        private BakedQuad.MaterialInfo info(int index, ModelBaker.Interner interner, boolean shared) {
            BakedQuad.MaterialInfo info = shared ? infos.get(index) : null;
            if (info == null) {
                byte shade = tables.infoShades()[index];
                BakedQuad.MaterialInfo made = materialInfo(sprites[tables.infoSprites()[index]], ChunkSectionLayer.values()[tables.infoLayers()[index]],
                        tables.infoTints()[index], shade < 0 ? null : DIRECTIONS[shade], tables.infoLights()[index]);
                if (made == null) {
                    throw new IllegalStateException("Material info " + index + " has a layer vanilla doesn't bake");
                }
                info = interner.materialInfo(made);
                if (shared) {
                    infos.set(index, info);
                }
            }
            return info;
        }
    }

    /** The quads that start at an offset in a section, made into a collection the way vanilla builds one. */
    static QuadCollection decode(ByteBuffer section, int offset, Resolved resolved, ModelBaker.Interner interner) {
        ByteBuffer in = section.duplicate().position(offset);
        boolean shared = resolved.shares(interner);
        QuadCollection.Builder builder = new QuadCollection.Builder();
        for (int list = 0; list <= CULLED.length; list++) {
            int count = ModelCacheFile.count(in);
            for (int q = 0; q < count; q++) {
                Vector3fc p0 = resolved.vector(in.getInt(), interner, shared);
                Vector3fc p1 = resolved.vector(in.getInt(), interner, shared);
                Vector3fc p2 = resolved.vector(in.getInt(), interner, shared);
                Vector3fc p3 = resolved.vector(in.getInt(), interner, shared);
                long uv0 = in.getLong();
                long uv1 = in.getLong();
                long uv2 = in.getLong();
                long uv3 = in.getLong();
                Direction direction = DIRECTIONS[in.get()];
                BakedQuad quad = new BakedQuad(p0, p1, p2, p3, uv0, uv1, uv2, uv3, direction, resolved.info(in.getInt(), interner, shared));
                if (list == 0) {
                    builder.addUnculledFace(quad);
                } else {
                    builder.addCulledFace(CULLED[list - 1], quad);
                }
            }
        }
        return builder.build();
    }
}
