package fr.novadev.novaprofil.data;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PaperItemsTest {

    @Test
    void paperComponentsBecomeTheGiveSyntax() {
        Map<String, Object> components = new LinkedHashMap<>();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", "minecraft:bread");
        assertEquals("minecraft:bread[]", PaperItems.describe(data));
        components.put("minecraft:enchantments", "{\"minecraft:sharpness\":5}");
        components.put("!minecraft:food", "{}");
        components.put("minecraft:custom_name", "\"A\"");
        data.put("components", components);
        assertEquals("minecraft:bread[minecraft:enchantments={\"minecraft:sharpness\":5},!minecraft:food,minecraft:custom_name=\"A\"]",
                PaperItems.describe(data));
    }
}
