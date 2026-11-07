package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.CuboidModelElement;
import net.minecraft.client.resources.model.cuboid.CuboidRotation;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.cuboid.ItemTransforms;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class CachedModelsTest {
    @Test
    void everyVanillaModelComesBackTheSame() throws Exception {
        Map<Identifier, UnbakedModel> models = vanillaModels();
        assertTrue(models.size() > 4000, "found " + models.size() + " models");

        Map<Identifier, UnbakedModel> read = roundTrip(models);

        assertEquals(models.keySet(), read.keySet());
        models.forEach((id, model) -> assertTrue(CachedModels.same(model, read.get(id)), id.toString()));
    }

    @Test
    void elementsKeepEveryDetail() throws Exception {
        CuboidModel model = parse("""
                {
                  "parent": "minecraft:block/block",
                  "ambientocclusion": false,
                  "gui_light": "front",
                  "textures": {
                    "particle": "#side",
                    "side": "minecraft:block/stone",
                    "glass": {"sprite": "minecraft:block/glass", "force_translucent": true}
                  },
                  "elements": [
                    {
                      "from": [0, 0, 0], "to": [16, 8, 16],
                      "rotation": {"origin": [8, 8, 8], "axis": "y", "angle": 22.5, "rescale": true},
                      "shade_direction_override": "up", "light_emission": 7,
                      "faces": {
                        "up": {"texture": "#glass", "tintindex": 1, "rotation": 90},
                        "down": {"texture": "#side", "cullface": "down", "uv": [0, 0, 16, 16]}
                      }
                    },
                    {
                      "from": [4, 4, 4], "to": [12, 12, 12],
                      "rotation": {"origin": [8, 8, 8], "x": 10, "y": 20, "z": 30},
                      "faces": {"north": {"texture": "#side"}}
                    }
                  ]
                }""");

        CuboidModel read = (CuboidModel) roundTrip(Map.of(Identifier.parse("test:block/detailed"), model)).get(Identifier.parse("test:block/detailed"));

        assertTrue(CachedModels.same(model, read));
        List<CuboidModelElement> elements = ((UnbakedCuboidGeometry) read.geometry()).elements();
        assertInstanceOf(CuboidRotation.SingleAxisRotation.class, elements.get(0).rotation().value());
        assertInstanceOf(CuboidRotation.EulerXYZRotation.class, elements.get(1).rotation().value());
        // Faces are baked in the map's order, which an EnumMap keeps whatever order they were written in
        assertInstanceOf(EnumMap.class, elements.get(0).faces());
        assertEquals(List.of(Direction.DOWN, Direction.UP), List.copyOf(elements.get(0).faces().keySet()));
        assertEquals(new Material(Identifier.parse("minecraft:block/glass"), true), read.textureSlots().values().values().stream()
                .map(CachedModels.Slots::material).filter(m -> m != null && m.forceTranslucent()).findFirst().orElseThrow());
        assertEquals("side", CachedModels.Slots.target(read.textureSlots().values().get("particle")));
    }

    @Test
    void displayTransformsKeepWhichAreShared() throws Exception {
        // The left hand falls back to the right hand's object; a transform written as {} equals the
        // shared no-transform but isn't it, which stops vanilla looking at the parent's
        CuboidModel model = parse("""
                {
                  "display": {
                    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375, 0.375, 0.375]},
                    "gui": {}
                  }
                }""");
        assertSame(model.transforms().thirdPersonRightHand(), model.transforms().thirdPersonLeftHand());

        CuboidModel read = (CuboidModel) roundTrip(Map.of(Identifier.parse("test:item/held"), model)).get(Identifier.parse("test:item/held"));

        assertTrue(CachedModels.same(model, read));
        assertSame(read.transforms().thirdPersonRightHand(), read.transforms().thirdPersonLeftHand());
        assertEquals(ItemTransform.NO_TRANSFORM, read.transforms().gui());
        assertNotSame(ItemTransform.NO_TRANSFORM, read.transforms().gui());
        assertSame(ItemTransform.NO_TRANSFORM, read.transforms().head());
        assertNull(roundTripOne(parse("{\"parent\": \"minecraft:item/generated\"}")).transforms());
    }

    @Test
    void sameTellsTheSharedNoTransformApart() throws Exception {
        CuboidModel written = parse("{\"display\": {\"gui\": {}}}");
        CuboidModel shared = parse("{\"display\": {\"head\": {\"rotation\": [0, 180, 0]}}}");
        CuboidModel sharedGui = new CuboidModel(written.geometry(), written.guiLight(), written.ambientOcclusion(),
                new ItemTransforms(ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM,
                        ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM, ItemTransform.NO_TRANSFORM,
                        ItemTransform.NO_TRANSFORM), written.textureSlots(), written.parent());

        assertEquals(written, sharedGui, "equal as records");
        assertFalse(CachedModels.same(written, sharedGui), "but not the same to vanilla");
        assertTrue(CachedModels.same(shared, roundTripOne(shared)));
    }

    @Test
    void modelsOfOtherKindsAreNotCached() throws Exception {
        Map<Identifier, UnbakedModel> models = new HashMap<>();
        models.put(Identifier.parse("minecraft:block/stone"), parse("{\"parent\": \"minecraft:block/cube_all\"}"));
        models.put(Identifier.parse("modid:block/special"), new UnbakedModel() {
        });

        assertFalse(CachedModels.encodable(models));
        assertNull(CachedModels.encode(models, new ModelCacheFile.Strings()));
    }

    @Test
    void anEmptySectionHasNoModels() {
        assertNull(CachedModels.decode(ByteBuffer.allocate(0), new String[0]));
    }

    private static CuboidModel roundTripOne(CuboidModel model) {
        Identifier id = Identifier.parse("test:block/one");
        return (CuboidModel) roundTrip(Map.of(id, model)).get(id);
    }

    private static Map<Identifier, UnbakedModel> roundTrip(Map<Identifier, UnbakedModel> models) {
        ModelCacheFile.Strings strings = new ModelCacheFile.Strings();
        byte[] section = CachedModels.encode(models, strings);
        assertNotNull(section, "encodable");
        return CachedModels.decode(ByteBuffer.wrap(section), strings.all().toArray(String[]::new));
    }

    private static CuboidModel parse(String json) {
        return CuboidModel.fromStream(new StringReader(json));
    }

    /** Every block and item model in Minecraft's client jar, parsed the way vanilla parses them. */
    private static Map<Identifier, UnbakedModel> vanillaModels() throws Exception {
        Path jar = Path.of(CuboidModel.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Map<Identifier, UnbakedModel> models = new HashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName();
                if (name.startsWith("assets/minecraft/models/") && name.endsWith(".json")) {
                    try (Reader reader = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                        String path = name.substring("assets/minecraft/models/".length(), name.length() - ".json".length());
                        models.put(Identifier.withDefaultNamespace(path), CuboidModel.fromStream(reader));
                    } catch (IOException e) {
                        throw new IOException(name, e);
                    }
                }
            }
        }
        return models;
    }
}
