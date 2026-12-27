package fr.novadev.novaprofil.data;

import org.bukkit.Bukkit;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/**
 * Sur Spigot, lit aussi les objets enregistrés en YAML par Paper ou Folia depuis 1.21.5 ({@code id}, {@code count},
 * {@code components}), que Spigot ne connaît pas. Paper et Folia lisent déjà les deux formats.
 */
public final class PaperItems implements ConfigurationSerializable {

    private static final String ITEM = ItemStack.class.getName();

    private PaperItems() {
    }

    /** À appeler avant de relire des objets. Sans effet sur Paper et Folia. */
    public static void install() {
        try {
            ItemStack.class.getMethod("serializeAsBytes");
        } catch (NoSuchMethodException spigot) {
            ConfigurationSerialization.registerClass(PaperItems.class, ITEM);
        }
    }

    public static void uninstall() {
        if (ConfigurationSerialization.getClassByAlias(ITEM) == PaperItems.class)
            ConfigurationSerialization.registerClass(ItemStack.class, ITEM);
    }

    /** Appelée par Bukkit pour chaque objet relu ; une erreur est journalisée par Bukkit et l'objet est absent. */
    public static ItemStack deserialize(Map<String, Object> data) throws ReflectiveOperationException {
        if (!data.containsKey("id") || !data.containsKey("schema_version"))
            return ItemStack.deserialize(data);
        Object unsafe = Bukkit.class.getMethod("getUnsafe").invoke(null);
        Object version = Class.forName("org.bukkit.UnsafeValues").getMethod("getDataVersion").invoke(unsafe);
        // Entre deux versions de Minecraft, le même texte peut avoir un autre sens : refuser plutôt qu'abîmer l'objet
        if (!version.equals(data.get("DataVersion")))
            throw new IllegalArgumentException("Item saved by Paper with another Minecraft version (data " + data.get("DataVersion")
                    + ", this server " + version + ")");
        ItemStack item = (ItemStack) Class.forName("org.bukkit.inventory.ItemFactory").getMethod("createItemStack", String.class)
                .invoke(Bukkit.getItemFactory(), describe(data));
        item.setAmount(((Number) data.get("count")).intValue());
        return item;
    }

    /** Écriture de la commande {@code /give} : {@code id[composant=valeur,!retiré]}. */
    static String describe(Map<String, Object> data) {
        StringBuilder text = new StringBuilder(String.valueOf(data.get("id"))).append('[');
        Object components = data.get("components");
        if (components instanceof Map)
            for (Map.Entry<?, ?> component : ((Map<?, ?>) components).entrySet()) {
                String key = String.valueOf(component.getKey());
                text.append(text.charAt(text.length() - 1) == '[' ? "" : ",").append(key);
                if (!key.startsWith("!"))
                    text.append('=').append(component.getValue());
            }
        return text.append(']').toString();
    }

    @Override
    public Map<String, Object> serialize() {
        throw new UnsupportedOperationException();
    }
}
