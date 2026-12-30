package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

final class Menus {

    static final class Menu implements InventoryHolder {
        private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void click(int slot, ClickType click) {
            Consumer<ClickType> action = actions.get(slot);
            if (action != null)
                action.accept(click);
        }

        private void set(int slot, ItemStack item, Consumer<ClickType> action) {
            inventory.setItem(slot, item);
            if (action != null)
                actions.put(slot, action);
        }
    }

    private Menus() {
    }

    static void openMain(SessionManager manager, Session session) {
        FileConfiguration config = manager.config();
        Menu menu = menu(config.getString("menu.title", ""), config.getInt("menu.size", 27));
        List<Profile> profiles = SessionManager.usable(session.account);
        List<Integer> slots = config.getIntegerList("menu.slots");
        int allowed = manager.slots(session.player);
        for (int i = 0; i < slots.size(); i++) {
            int slot = slots.get(i);
            if (i < profiles.size()) {
                Profile profile = profiles.get(i);
                boolean active = profile.getId().equals(session.account.active);
                boolean overflow = manager.isOverflow(session, profile);
                ItemStack item = item(manager, config, "menu." + (overflow ? "overflow" : active ? "active" : "profile"), profile);
                List<Modes.Mode> conversions = overflow ? Collections.emptyList() : manager.modes().conversions(session.player, profile);
                addLore(manager, item, "mode-lore", profile);
                addLines(manager, item, manager.extraLore(profile), profile);
                if (!conversions.isEmpty())
                    addLore(manager, item, "convert-lore", profile);
                menu.set(slot, item, click -> {
                    if (click == ClickType.SHIFT_LEFT && !conversions.isEmpty())
                        openConvert(manager, session, profile, conversions);
                    else if (click.isRightClick())
                        openDelete(manager, session, profile);
                    else if (click.isLeftClick())
                        manager.select(session, profile.getId());
                });
            } else if (i < allowed) {
                menu.set(slot, item(manager, config, "menu.available", null), click -> startCreation(manager, session, click));
            } else {
                menu.set(slot, item(manager, config, "menu.locked", null), null);
            }
        }
        open(session, menu);
    }

    private static void startCreation(SessionManager manager, Session session, ClickType click) {
        FileConfiguration config = manager.config();
        boolean manual = "MANUAL".equalsIgnoreCase(config.getString("name.mode"))
                || (config.getBoolean("name.allow-custom-name") && click.isRightClick());
        if (!manual) {
            openCreate(manager, session, manager.randomName(session.account));
            return;
        }
        session.naming = true;
        session.player.closeInventory();
        manager.send(session.player, "type-name");
    }

    static void openCreate(SessionManager manager, Session session, String name) {
        List<Modes.Mode> choices = manager.modes().choices(session.player);
        if (choices.size() > 1)
            openModes(manager, session, "menu.create-title", choices, null, mode -> openConfirmCreate(manager, session, name, mode.id));
        else
            openConfirmCreate(manager, session, name, choices.isEmpty() ? manager.modes().defaultId() : choices.get(0).id);
    }

    private static void openConfirmCreate(SessionManager manager, Session session, String name, String mode) {
        Profile profile = new Profile(null, null, name, System.currentTimeMillis(), Profile.State.ACTIVE, 0, mode);
        openConfirm(manager, session, manager.config(), "confirm-create", profile, () -> manager.create(session, name, mode));
    }

    private static void openConvert(SessionManager manager, Session session, Profile profile, List<Modes.Mode> choices) {
        Consumer<Modes.Mode> chosen = mode -> openConfirm(manager, session, manager.modes().config, "confirm-convert",
                new Profile(profile.getId(), profile.getAccount(), profile.getName(), profile.getCreatedAt(), Profile.State.ACTIVE, 0, mode.id),
                () -> manager.changeMode(session.player, session, profile, mode));
        if (choices.size() == 1)
            chosen.accept(choices.get(0));
        else
            openModes(manager, session, "menu.convert-title", choices, profile, chosen);
    }

    private static void openModes(SessionManager manager, Session session, String title, List<Modes.Mode> choices, Profile profile,
                                  Consumer<Modes.Mode> chosen) {
        FileConfiguration config = manager.modes().config;
        // Agrandi si besoin pour montrer tous les modes. shortcut: 53 modes au plus, ajouter des pages au-delà.
        int size = Math.min(54, Math.max(config.getInt("menu.size", 27), choices.size() / 9 * 9 + 9));
        Menu menu = menu(config.getString(title, ""), size);
        int cancel = config.getInt("menu.cancel-slot", menu.inventory.getSize() - 1);
        Function<Integer, Boolean> free = slot -> slot >= 0 && slot < menu.inventory.getSize() && slot != cancel && !menu.actions.containsKey(slot);
        for (Modes.Mode mode : choices) {
            int slot = config.getInt(mode.item + ".slot", -1);
            for (int i = 0; !free.apply(slot) && i < menu.inventory.getSize(); i++)
                slot = i;
            if (free.apply(slot))
                menu.set(slot, item(manager, config, mode.item, profile), click -> chosen.accept(mode));
        }
        if (cancel >= 0 && cancel < menu.inventory.getSize())
            menu.set(cancel, item(manager, manager.config(), "menu.cancel", null), click -> openMain(manager, session));
        open(session, menu);
    }

    private static void openDelete(SessionManager manager, Session session, Profile profile) {
        openConfirm(manager, session, manager.config(), "confirm-delete", profile, () -> manager.delete(session, profile.getId()));
    }

    private static void openConfirm(SessionManager manager, Session session, FileConfiguration config, String key, Profile profile,
                                    Runnable confirmed) {
        Menu menu = menu(config.getString("menu." + key + "-title", ""), 27);
        ItemStack item = item(manager, config, "menu." + key, profile);
        addLore(manager, item, "mode-lore", profile);
        menu.set(11, item, click -> confirmed.run());
        menu.set(15, item(manager, manager.config(), "menu.cancel", null), click -> openMain(manager, session));
        open(session, menu);
    }

    private static Menu menu(String title, int size) {
        Menu menu = new Menu();
        menu.inventory = Bukkit.createInventory(menu, size, color(title));
        return menu;
    }

    private static void open(Session session, Menu menu) {
        session.openMenu = menu;
        session.player.openInventory(menu.inventory);
    }

    private static ItemStack item(SessionManager manager, FileConfiguration config, String path, Profile profile) {
        Material material = Material.matchMaterial(config.getString(path + ".material", "STONE"));
        ItemStack item = new ItemStack(material == null ? Material.STONE : material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(fill(manager, config.getString(path + ".name", ""), profile));
        List<String> lore = new ArrayList<>();
        for (String line : config.getStringList(path + ".lore"))
            lore.add(fill(manager, line, profile));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /** Lignes de modes.yml ajoutées sous un profil. */
    private static void addLore(SessionManager manager, ItemStack item, String key, Profile profile) {
        if (manager.modes().enabled)
            addLines(manager, item, manager.modes().config.getStringList("menu." + key), profile);
    }

    private static void addLines(SessionManager manager, ItemStack item, List<String> lines, Profile profile) {
        ItemMeta meta = item.getItemMeta();
        List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
        for (String line : lines)
            lore.add(fill(manager, line, profile));
        meta.setLore(lore);
        item.setItemMeta(meta);
    }

    private static String fill(SessionManager manager, String text, Profile profile) {
        Modes.Mode mode = profile == null ? null : manager.modes().of(profile);
        if (mode != null)
            text = text.replace("{mode}", mode.name).replace("{tag}", mode.tag);
        if (profile != null)
            text = text.replace("{name}", profile.getName())
                    .replace("{date}", new SimpleDateFormat("dd/MM/yyyy").format(new Date(profile.getCreatedAt())));
        return color(text);
    }

    private static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }
}
