package fr.novadev.novaprofil.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Appelé sur le thread principal pour chaque étape de la vie d'un profil. */
public final class ProfileEvent extends Event {

    public enum Type {
        /** Profil enregistré, pas encore chargé. Peut venir d'un autre serveur (Redis). */
        CREATE,
        /** Profil supprimé. Peut venir d'un autre serveur (Redis). */
        DELETE,
        /** Le joueur a changé de profil ; suivi de LOAD. */
        SELECT,
        /** Données chargées, le joueur peut jouer. */
        LOAD,
        /** Juste avant la sauvegarde ; le profil est encore actif. */
        UNLOAD
    }

    private static final HandlerList HANDLERS = new HandlerList();

    private final Type type;
    private final Profile profile;
    private boolean destinationHandled;

    public ProfileEvent(Type type, Profile profile) {
        this.type = type;
        this.profile = profile;
    }

    public Type getType() {
        return type;
    }

    public Profile getProfile() {
        return profile;
    }

    public boolean isDestinationHandled() {
        return destinationHandled;
    }

    /** Pendant SELECT : le plugin téléporte lui-même le joueur (ex. vers son île), NovaProfil ne le fait pas. */
    public void setDestinationHandled(boolean destinationHandled) {
        this.destinationHandled = destinationHandled;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
