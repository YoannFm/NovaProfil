package fr.novadev.novaprofil;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ContextCalculator;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

/** Donne à LuckPerms le mode du profil actif. À part : cette classe ne se charge pas sans LuckPerms. */
final class LuckPermsContext {

    private LuckPermsContext() {
    }

    /** Renvoie l'action à appeler quand le mode d'un joueur change. */
    static Consumer<Player> install(SessionManager manager) {
        LuckPerms luckPerms = LuckPermsProvider.get();
        ContextCalculator<Player> calculator = (player, contexts) -> {
            Modes modes = manager.modes();
            String key = modes.config.getString("luckperms-context", "");
            // Le profil sélectionné suffit : les permissions restent bonnes pendant une sauvegarde.
            Modes.Mode mode = modes.of(manager.getSelectedProfile(player.getUniqueId()));
            if (mode != null && !key.trim().isEmpty())
                contexts.accept(key, mode.id);
        };
        luckPerms.getContextManager().registerCalculator(calculator);
        return player -> luckPerms.getContextManager().signalContextUpdate(player);
    }
}
