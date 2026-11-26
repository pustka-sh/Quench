package sh.pustka.quench.launch.mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ContentFileTest {
    @Test
    void readsBlocksItemsAndTheirSettings() throws ModLoadingException {
        ContentFile content = ContentFile.parse("""
                {
                  "blocks": {
                    "ruby_block": {"strength": [3.0, 6.0], "sound": "metal", "requiresTool": true,
                                   "item": {"tab": "minecraft:building_blocks", "after": "minecraft:emerald_block"}},
                    "ruby_lamp": {"copy": "minecraft:redstone_lamp", "properties": {"lit": "boolean"}, "default": {"lit": false},
                                  "light": {"lit=true": 15}, "behavior": "com.example.RubyLamp"},
                    "dust": {"strength": 0.5, "item": false}
                  },
                  "items": {
                    "ruby": {"tab": "minecraft:ingredients"},
                    "ruby_axe": {"tool": {"kind": "axe", "material": "diamond", "damage": 5.0, "speed": -3.0}, "rarity": "rare"}
                  }
                }""", "examplemod.content.json");

        assertEquals(List.of("ruby_block", "ruby_lamp", "dust"), content.blocks().stream().map(ContentFile.Block::name).toList());
        ContentFile.Block ruby = content.blocks().get(0);
        assertEquals(3.0f, ruby.hardness());
        assertEquals(6.0f, ruby.resistance());
        assertTrue(ruby.requiresTool());
        assertEquals("minecraft:emerald_block", ruby.item().after());
        assertEquals("ruby_block", ruby.item().name(), "a block's item has the block's name");

        ContentFile.Block lamp = content.blocks().get(1);
        assertEquals(List.of(new ContentFile.Property("lit", true, 0, 1)), lamp.properties());
        assertEquals(Map.of("lit", "false"), lamp.defaults());
        assertEquals(Map.of("lit=true", 15), lamp.lightByState());
        assertEquals("com.example.RubyLamp", lamp.behavior());

        assertNull(content.blocks().get(2).item(), "\"item\": false means no item");
        assertEquals(0.5f, content.blocks().get(2).resistance(), "one number sets both");
        ContentFile.Tool axe = content.items().get(1).tool();
        assertEquals("axe", axe.kind());
        assertEquals("diamond", axe.material());
        assertEquals(-3.0f, axe.speed());
    }

    @Test
    void customToolMaterials() throws ModLoadingException {
        ContentFile content = ContentFile.parse("""
                {"items": {"ruby_axe": {"tool": {"kind": "axe", "damage": 5.0, "speed": -3.0,
                  "material": {"durability": 1200, "speed": 7.5, "attackDamageBonus": 2.5, "enchantability": 18,
                               "incorrectFor": "minecraft:incorrect_for_iron_tool", "repairWith": "examplemod:rubies"}}}}}""", "f.json");

        assertEquals(new ContentFile.Material(1200, 7.5f, 2.5f, 18, "minecraft:incorrect_for_iron_tool", "examplemod:rubies"),
                content.items().getFirst().tool().custom());
    }

    @Test
    void reportsEveryProblemAtOnce() {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ContentFile.parse("""
                {
                  "blocks": {
                    "Bad Name": {},
                    "lamp": {"properties": {"lit": "boolean"}, "default": {"lit": 3, "level": 1}, "light": 16, "colour": "red"},
                    "tool_block": {"item": {"stack": 16, "durability": 50}}
                  },
                  "items": {
                    "axe": {"tool": {"kind": "spoon", "material": 5}, "after": "minecraft:stone"}
                  },
                  "entities": {}
                }""", "broken.json"));

        assertEquals(List.of(
                "broken.json: unknown field \"entities\"; use \"blocks\" and \"items\"",
                "broken.json: block Bad Name: names take a-z, 0-9, _, ., / and -",
                "broken.json: block lamp: unknown field \"colour\"",
                "broken.json: block lamp: \"light\" must be a light level 0 to 15, or levels by state, such as {\"lit=true\": 15}",
                "broken.json: block lamp: \"default\" gives \"lit\" the value 3, which it can't take",
                "broken.json: block lamp: \"default\" sets \"level\", which isn't one of its \"properties\"",
                "broken.json: block tool_block's item: an item that wears out can't stack; leave out \"stack\"",
                "broken.json: item axe: its tool's \"kind\" must be one of [axe, pickaxe, shovel, hoe, sword]",
                "broken.json: item axe: its tool's \"material\" must be a vanilla material's name, such as \"iron\" or \"diamond\", or a material of its own",
                "broken.json: item axe: its tool needs \"damage\" and \"speed\", as vanilla's tools set them: a diamond axe has 5.0 and -3.0",
                "broken.json: item axe: \"after\" places it in a creative tab, so it needs a \"tab\" too"), e.problems());
    }
}
