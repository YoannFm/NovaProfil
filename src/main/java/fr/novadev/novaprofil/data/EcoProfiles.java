package fr.novadev.novaprofil.data;

import com.willfp.eco.core.Eco;
import com.willfp.eco.core.data.PlayerProfile;
import com.willfp.eco.core.data.keys.PersistentDataKey;
import com.willfp.eco.util.PlayerUtils;
import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.logging.Level;

/**
 * Range les données des plugins eco (EcoSkills, EcoPets, EcoQuests, EcoCollections, EcoBits...) sous l'UUID du profil.
 * Rien n'est copié au changement de profil : eco lit et écrit simplement ailleurs.
 */
public final class EcoProfiles implements Listener {

    private EcoProfiles() {
    }

    /** Faux si cette version d'eco ne sait pas séparer les données. */
    public static boolean install(Plugin plugin, UnaryOperator<UUID> dataId) {
        try {
            Eco.get().setPlayerProfileResolver(player -> dataId.apply(player.getUniqueId()));
        } catch (LinkageError tooOld) {
            plugin.getLogger().log(Level.SEVERE, "eco est trop ancien (2026.49 conseillé) :"
                    + " compétences, familiers, quêtes et collections restent COMMUNS à tous les profils", tooOld);
            return false;
        }
        Bukkit.getPluginManager().registerEvents(new EcoProfiles(), plugin);
        return true;
    }

    /** Les classements d'eco cherchent le nom sous l'UUID classé : sans ceci, un profil y serait « Unknown Player ». */
    @EventHandler
    public void onLoad(ProfileEvent event) {
        Profile profile = event.getProfile();
        Player player = Bukkit.getPlayer(profile.getAccount());
        if (event.getType() != ProfileEvent.Type.LOAD || player == null || profile.getId().equals(profile.getAccount()))
            return;
        PlayerUtils.updateSavedDisplayName(player);
        String suffix = " (" + profile.getName() + ")";
        for (PersistentDataKey<?> key : PersistentDataKey.values()) {
            String id = key.getKey().toString();
            if (id.equals("eco:player_name"))
                write(profile, key, player.getName() + suffix);
            else if (id.equals("eco:player_display_name"))
                write(profile, key, player.getDisplayName() + suffix);
        }
    }

    @SuppressWarnings("unchecked")
    private static void write(Profile profile, PersistentDataKey<?> key, String name) {
        PlayerProfile.load(profile.getId()).write((PersistentDataKey<String>) key, name);
    }
}
