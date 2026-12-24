package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** Contenu de modes.yml. Immuable : un rechargement crée un nouvel objet. */
final class Modes {

    static final class Mode {
        final String id;
        /** Chemin de l'icône dans modes.yml. */
        final String item;
        final String name;
        final String tag;
        final String permission;
        final Set<String> convertTo;
        final Set<String> island;
        final Set<String> pickup;
        final Set<String> features;
        final List<String> commands;
        final List<String> commandsFromOthers;

        private Mode(String id, ConfigurationSection section) {
            this.id = id;
            this.item = section.getCurrentPath() + ".item";
            this.name = section.getString("name", id);
            this.tag = section.getString("tag", "");
            this.permission = section.getString("permission", "");
            this.convertTo = new HashSet<>(values(section, "convert-to"));
            this.island = accepted(section, "island");
            this.pickup = accepted(section, "pickup");
            this.features = new HashSet<>(values(section, "blocked-features"));
            this.commands = values(section, "blocked-commands");
            this.commandsFromOthers = values(section, "blocked-commands-from-others");
        }

        private static Set<String> accepted(ConfigurationSection section, String key) {
            return section.contains(key) ? new HashSet<>(values(section, key)) : Collections.singleton(ALL);
        }

        /** Une valeur seule ou une liste. */
        private static List<String> values(ConfigurationSection section, String key) {
            Object value = section.get(key);
            List<String> values = new ArrayList<>();
            for (Object entry : value instanceof Collection ? (Collection<?>) value : Collections.singletonList(value))
                if (entry != null && !entry.toString().trim().isEmpty())
                    values.add(entry.toString().trim().toLowerCase(Locale.ROOT));
            return values;
        }
    }

    private static final String ALL = "all";
    private static final String SOLO = "solo";

    final FileConfiguration config;
    final boolean enabled;
    private final Map<String, Mode> modes = new LinkedHashMap<>();
    private final Mode fallback;

    Modes(FileConfiguration config, Logger logger) {
        this.config = config;
        ConfigurationSection list = config.getConfigurationSection("modes");
        if (list != null)
            for (String key : list.getKeys(false)) {
                String id = key.toLowerCase(Locale.ROOT);
                if (!list.isConfigurationSection(key) || id.length() > 32 || id.equals(ALL) || id.equals(SOLO))
                    logger.warning("modes.yml : mode « " + key + " » ignoré (réglages absents, nom réservé ou de plus de 32 caractères)");
                else
                    modes.put(id, new Mode(id, list.getConfigurationSection(key)));
            }
        enabled = config.getBoolean("enabled", true) && !modes.isEmpty();
        Mode chosen = modes.get(config.getString("default", "normal").toLowerCase(Locale.ROOT));
        if (chosen == null && !modes.isEmpty()) {
            chosen = modes.values().iterator().next();
            logger.warning("modes.yml : le mode par défaut n'existe pas, « " + chosen.id + " » est utilisé");
        }
        fallback = chosen;
        for (Mode mode : modes.values()) {
            Set<String> unknown = new HashSet<>(mode.convertTo);
            Set<String> accepted = new HashSet<>(mode.island);
            accepted.addAll(mode.pickup);
            accepted.remove(ALL);
            accepted.remove(SOLO);
            unknown.addAll(accepted);
            unknown.removeAll(modes.keySet());
            if (!unknown.isEmpty())
                logger.warning("modes.yml : le mode « " + mode.id + " » cite des modes inconnus : " + unknown);
        }
    }

    /** Null si les modes sont désactivés. */
    Mode of(Profile profile) {
        return enabled ? of(profile == null ? "" : profile.getMode()) : null;
    }

    private Mode of(String id) {
        return modes.getOrDefault(id, fallback);
    }

    /** Null si ce mode n'existe pas. */
    Mode find(String id) {
        return modes.get(id.toLowerCase(Locale.ROOT));
    }

    Set<String> ids() {
        return modes.keySet();
    }

    /** Identifiant à enregistrer pour un profil créé sans choix. */
    String defaultId() {
        return fallback == null ? "" : fallback.id;
    }

    /** Modes proposés à la création. */
    List<Mode> choices(Player player) {
        if (!enabled || !config.getBoolean("choose-on-create", true))
            return Collections.emptyList();
        return allowed(player, modes.keySet());
    }

    /** Modes que le joueur peut donner lui-même à ce profil. */
    List<Mode> conversions(Player player, Profile profile) {
        Mode current = of(profile);
        return current == null ? Collections.emptyList() : allowed(player, current.convertTo);
    }

    private List<Mode> allowed(Player player, Set<String> ids) {
        List<Mode> allowed = new ArrayList<>();
        for (Mode mode : modes.values())
            if (ids.contains(mode.id) && (mode.permission.isEmpty() || player.hasPermission(mode.permission)))
                allowed.add(mode);
        return allowed;
    }

    boolean canShareIsland(String modeA, String modeB) {
        if (!enabled)
            return true;
        Mode a = of(modeA);
        Mode b = of(modeB);
        return accepts(a.island, b) && accepts(b.island, a);
    }

    boolean canPickup(Profile picker, Profile thrower) {
        return !enabled || accepts(of(picker).pickup, of(thrower));
    }

    private static boolean accepts(Set<String> accepted, Mode other) {
        return accepted.contains(ALL) || accepted.contains(other.id);
    }

    boolean anyMatchFromOthers(String[] words) {
        for (Mode mode : modes.values())
            if (matches(mode.commandsFromOthers, words))
                return true;
        return false;
    }

    /** La commande tapée est-elle dans la liste, sous n'importe lequel de ses noms ? */
    static boolean matches(List<String> entries, String[] words) {
        if (entries.isEmpty())
            return false;
        Set<String> names = new HashSet<>();
        names.add(words[0]);
        names.add(words[0].substring(words[0].indexOf(':') + 1));
        PluginCommand command = Bukkit.getPluginCommand(words[0]);
        if (command != null) {
            names.add(command.getName().toLowerCase(Locale.ROOT));
            for (String alias : command.getAliases())
                names.add(alias.toLowerCase(Locale.ROOT));
        }
        for (String entry : entries) {
            String[] wanted = entry.split("\\s+");
            boolean match = names.contains(wanted[0]) && words.length >= wanted.length;
            for (int i = 1; match && i < wanted.length; i++)
                match = wanted[i].equals(words[i]);
            if (match)
                return true;
        }
        return false;
    }
}
