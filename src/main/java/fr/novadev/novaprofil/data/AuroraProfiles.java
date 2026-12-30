package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.Profile;
import fr.novadev.novaprofil.api.ProfileAPI;
import fr.novadev.novaprofil.api.ProfileEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Données d'Aurora et de ses plugins (stash, quêtes, collections...) séparées par profil : Aurora les échange lui-même.
 * Par réflexion : Aurora est compilé pour Java 25, NovaProfil pour Java 8.
 */
public final class AuroraProfiles implements Listener {

    private final Plugin plugin;
    private final Object users;
    private final Method switchProfile;
    private final Method removeProfile;
    private final Consumer<UUID> kick;

    AuroraProfiles(Plugin plugin, Object users, Method switchProfile, Method removeProfile, Consumer<UUID> kick) {
        this.plugin = plugin;
        this.users = users;
        this.switchProfile = switchProfile;
        this.removeProfile = removeProfile;
        this.kick = kick;
    }

    /**
     * Sans effet, sauf un avertissement, si cette version d'Aurora ne connaît pas les profils.
     *
     * @param kick déconnecte un compte resté sur les données de son ancien profil
     */
    public static void install(Plugin plugin, ProfileAPI api, Consumer<UUID> kick) {
        try {
            ClassLoader loader = Bukkit.getPluginManager().getPlugin("Aurora").getClass().getClassLoader();
            Class<?> type = Class.forName("gg.auroramc.aurora.api.user.ProfileProvider", true, loader);
            Object users = Class.forName("gg.auroramc.aurora.api.AuroraAPI", true, loader).getMethod("getUserManager").invoke(null);
            Method switchProfile = users.getClass().getMethod("switchProfile", UUID.class, UUID.class);
            Method removeProfile = users.getClass().getMethod("removeProfile", UUID.class, UUID.class);
            users.getClass().getMethod("setProfileProvider", type)
                    .invoke(users, Proxy.newProxyInstance(loader, new Class<?>[]{type}, provider(api)));
            Bukkit.getPluginManager().registerEvents(new AuroraProfiles(plugin, users, switchProfile, removeProfile, kick), plugin);
            plugin.getLogger().info("Aurora : données séparées par profil");
        } catch (ReflectiveOperationException | LinkageError tooOld) {
            plugin.getLogger().warning("Cette version d'Aurora ne connaît pas les profils :"
                    + " ses données restent COMMUNES à tous les profils (" + tooOld + ")");
        }
    }

    /** Aurora appelle ces méthodes depuis ses propres threads : tout est lu en mémoire. */
    static InvocationHandler provider(ProfileAPI api) {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "getActiveProfile":
                    // Aurora le demande à la connexion, avant que le profil soit chargé : celui qui va l'être.
                    Profile active = api.getActiveProfile((UUID) args[0]);
                    return usableId(active != null ? active : api.getSelectedProfile((UUID) args[0]));
                case "getLegacyProfile":
                    // Le premier profil d'un joueur déjà connu du serveur a l'UUID du compte
                    // Supprimé, Aurora effacerait avec lui tout ce que le joueur avait : null les donne au profil joué.
                    return usableId(api.getProfile((UUID) args[0]));
                case "getName":
                    Profile named = api.getProfile((UUID) args[0]);
                    return named == null ? null : named.getName();
                case "isDeleted":
                    Profile profile = api.getProfile((UUID) args[0]);
                    return profile != null && !profile.isUsable();
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "NovaProfil";
                default:
                    throw new UnsupportedOperationException(method.toString());
            }
        };
    }

    private static UUID usableId(Profile profile) {
        return profile == null || !profile.isUsable() ? null : profile.getId();
    }

    /** Avant les autres plugins : ils peuvent lire les données du nouveau profil dans leur propre écouteur. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onProfile(ProfileEvent event) {
        Method change = event.getType() == ProfileEvent.Type.LOAD ? switchProfile
                : event.getType() == ProfileEvent.Type.DELETE ? removeProfile : null;
        if (change == null)
            return;
        Profile profile = event.getProfile();
        try {
            change.invoke(users, profile.getAccount(), profile.getId());
        } catch (InvocationTargetException | IllegalAccessException error) {
            plugin.getLogger().log(Level.SEVERE, "Données d'Aurora non mises à jour (" + event.getType() + ") pour " + profile.getAccount(), error);
            if (change == switchProfile)
                kick.accept(profile.getAccount());
        }
    }
}
