package fr.novadev.novaprofil.api;

import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Appelé sur le thread principal avant qu'un profil change de mode. L'annuler refuse le changement. */
public final class ProfileModeEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Profile profile;
    private final String newMode;
    private boolean cancelled;

    public ProfileModeEvent(Profile profile, String newMode) {
        this.profile = profile;
        this.newMode = newMode;
    }

    /** Le profil, encore dans son ancien mode. */
    public Profile getProfile() {
        return profile;
    }

    public String getNewMode() {
        return newMode;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancelled) {
        this.cancelled = cancelled;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
