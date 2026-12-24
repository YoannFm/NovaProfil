package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.ProfileDataHandler;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Inventaire, Ender Chest, santé, faim, expérience et effets. */
public final class PlayerStateHandler implements ProfileDataHandler {

    @Override
    public String key() {
        return "player";
    }

    @Override
    public boolean external() {
        return false;
    }

    @Override
    public String save(Player player) {
        YamlConfiguration yaml = new YamlConfiguration();
        write(yaml, "inventory", player.getInventory());
        write(yaml, "ender", player.getEnderChest());
        // Un joueur mort est sauvegardé vivant, sinon il mourrait en boucle au chargement.
        boolean alive = player.getHealth() > 0;
        yaml.set("health", alive ? player.getHealth() : 20D);
        yaml.set("food", alive ? player.getFoodLevel() : 20);
        yaml.set("saturation", (double) player.getSaturation());
        yaml.set("exhaustion", (double) player.getExhaustion());
        yaml.set("level", player.getLevel());
        yaml.set("exp", (double) player.getExp());
        yaml.set("total-exp", player.getTotalExperience());
        yaml.set("effects", new ArrayList<>(player.getActivePotionEffects()));
        return yaml.saveToString();
    }

    @Override
    public void load(Player player, String data) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        if (data != null)
            yaml.loadFromString(data);
        // Tout est relu avant de toucher au joueur : une donnée illisible ne laisse pas un état à moitié chargé.
        Map<Integer, ItemStack> inventory = read(yaml, "inventory", player.getInventory());
        Map<Integer, ItemStack> ender = read(yaml, "ender", player.getEnderChest());

        apply(player.getInventory(), inventory);
        apply(player.getEnderChest(), ender);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects()))
            player.removePotionEffect(effect.getType());
        List<?> effects = yaml.getList("effects", new ArrayList<>());
        for (Object effect : effects)
            if (effect instanceof PotionEffect)
                player.addPotionEffect((PotionEffect) effect);
        player.setHealth(Math.min(yaml.getDouble("health", 20), player.getMaxHealth()));
        player.setFoodLevel(yaml.getInt("food", 20));
        player.setSaturation((float) yaml.getDouble("saturation", 5));
        player.setExhaustion((float) yaml.getDouble("exhaustion", 0));
        player.setTotalExperience(yaml.getInt("total-exp", 0));
        player.setLevel(yaml.getInt("level", 0));
        player.setExp((float) yaml.getDouble("exp", 0));
        player.setFireTicks(0);
        player.setFallDistance(0);
    }

    private static void write(YamlConfiguration yaml, String path, Inventory inventory) {
        ItemStack[] contents = inventory.getContents();
        int count = 0;
        for (int slot = 0; slot < contents.length; slot++) {
            if (contents[slot] == null || contents[slot].getType().name().equals("AIR"))
                continue;
            yaml.set(path + ".items." + slot, contents[slot]);
            count++;
        }
        yaml.set(path + ".count", count);
    }

    private static Map<Integer, ItemStack> read(YamlConfiguration yaml, String path, Inventory inventory) {
        Map<Integer, ItemStack> items = new TreeMap<>();
        ConfigurationSection section = yaml.getConfigurationSection(path + ".items");
        if (section != null) {
            for (String slot : section.getKeys(false)) {
                ItemStack item = section.getItemStack(slot);
                if (item == null || Integer.parseInt(slot) >= inventory.getSize())
                    throw new IllegalStateException("Objet illisible dans " + path + ", emplacement " + slot);
                items.put(Integer.parseInt(slot), item);
            }
        }
        // Bukkit retire en silence un objet qu'il ne reconnaît pas : on refuse de charger plutôt que de le perdre.
        if (items.size() != yaml.getInt(path + ".count", 0))
            throw new IllegalStateException("Objets manquants dans " + path);
        return items;
    }

    private static void apply(Inventory inventory, Map<Integer, ItemStack> items) {
        inventory.clear();
        for (Map.Entry<Integer, ItemStack> item : items.entrySet())
            inventory.setItem(item.getKey(), item.getValue());
    }
}
