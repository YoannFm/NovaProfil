package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.ProfileDataHandler;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Statistiques Minecraft (temps de jeu, blocs minés, monstres tués...), une ligne CLE=valeur par statistique non nulle. */
public final class StatisticHandler implements ProfileDataHandler {

    /** Clé -> { statistique, matériau ou type d'entité ou null }. Rempli au premier usage. */
    private volatile Map<String, Object[]> known;

    @Override
    public String key() {
        return "statistics";
    }

    @Override
    public boolean external() {
        return false;
    }

    @Override
    public String save(Player player) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Object[]> stat : known(player).entrySet()) {
            int value = get(player, stat.getValue());
            if (value != 0)
                out.append(stat.getKey()).append('=').append(value).append('\n');
        }
        return out.toString();
    }

    @Override
    public void load(Player player, String data) {
        Map<String, Integer> wanted = new HashMap<>();
        if (data != null) {
            for (String line : data.split("\n")) {
                int separator = line.indexOf('=');
                if (separator > 0)
                    wanted.put(line.substring(0, separator), Integer.parseInt(line.substring(separator + 1)));
            }
        }
        for (Map.Entry<String, Object[]> stat : known(player).entrySet()) {
            int value = wanted.getOrDefault(stat.getKey(), 0);
            if (get(player, stat.getValue()) != value)
                set(player, stat.getValue(), value);
        }
    }

    private Map<String, Object[]> known(Player player) {
        Map<String, Object[]> ready = known;
        if (ready != null)
            return ready;
        Map<String, Object[]> found = new LinkedHashMap<>();
        for (Statistic statistic : Statistic.values()) {
            switch (statistic.getType()) {
                case UNTYPED:
                    test(found, player, statistic.name(), statistic, null);
                    break;
                case ENTITY:
                    for (EntityType type : EntityType.values())
                        test(found, player, statistic.name() + ":" + type.name(), statistic, type);
                    break;
                default:
                    for (Material material : Material.values())
                        if (!material.name().startsWith("LEGACY_"))
                            test(found, player, statistic.name() + ":" + material.name(), statistic, material);
            }
        }
        known = found;
        return found;
    }

    /** Garde seulement les combinaisons que cette version de Minecraft accepte. */
    private static void test(Map<String, Object[]> found, Player player, String key, Statistic statistic, Object target) {
        Object[] stat = {statistic, target};
        try {
            get(player, stat);
            found.put(key, stat);
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // Combinaison inexistante (ex. "miné" pour un objet qui n'est pas un bloc).
        }
    }

    private static int get(Player player, Object[] stat) {
        Statistic statistic = (Statistic) stat[0];
        if (stat[1] instanceof Material)
            return player.getStatistic(statistic, (Material) stat[1]);
        if (stat[1] instanceof EntityType)
            return player.getStatistic(statistic, (EntityType) stat[1]);
        return player.getStatistic(statistic);
    }

    private static void set(Player player, Object[] stat, int value) {
        Statistic statistic = (Statistic) stat[0];
        if (stat[1] instanceof Material)
            player.setStatistic(statistic, (Material) stat[1], value);
        else if (stat[1] instanceof EntityType)
            player.setStatistic(statistic, (EntityType) stat[1], value);
        else
            player.setStatistic(statistic, value);
    }
}
