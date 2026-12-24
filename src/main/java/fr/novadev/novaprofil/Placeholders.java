package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;

/** %novaprofil_name%, %novaprofil_mode%, %novaprofil_mode_id% et %novaprofil_tag%, pour TAB, les menus, le chat... */
final class Placeholders extends PlaceholderExpansion {

    private final SessionManager manager;

    Placeholders(SessionManager manager) {
        this.manager = manager;
    }

    @Override
    public String getIdentifier() {
        return "novaprofil";
    }

    @Override
    public String getAuthor() {
        return "NovaDev";
    }

    @Override
    public String getVersion() {
        return "1.0.0";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String key) {
        Profile profile = player == null ? null : manager.getSelectedProfile(player.getUniqueId());
        Modes.Mode mode = profile == null ? null : manager.modes().of(profile);
        switch (key.toLowerCase()) {
            case "name":
                return profile == null ? "" : profile.getName();
            case "mode":
                return mode == null ? "" : ChatColor.translateAlternateColorCodes('&', mode.name);
            case "mode_id":
                return mode == null ? "" : mode.id;
            case "tag":
                return mode == null ? "" : ChatColor.translateAlternateColorCodes('&', mode.tag);
            default:
                return null;
        }
    }
}
