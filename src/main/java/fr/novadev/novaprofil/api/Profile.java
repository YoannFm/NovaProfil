package fr.novadev.novaprofil.api;

import java.util.UUID;

/** Un profil. Immuable : l'identifiant permanent est {@link #getId()}, jamais le nom. */
public final class Profile {

    public enum State { ACTIVE, DELETED, PURGED }

    private final UUID id;
    private final UUID account;
    private final String name;
    private final long createdAt;
    private final State state;
    private final long deletedAt;
    private final String mode;

    public Profile(UUID id, UUID account, String name, long createdAt, State state, long deletedAt) {
        this(id, account, name, createdAt, state, deletedAt, "");
    }

    public Profile(UUID id, UUID account, String name, long createdAt, State state, long deletedAt, String mode) {
        this.id = id;
        this.account = account;
        this.name = name;
        this.createdAt = createdAt;
        this.state = state;
        this.deletedAt = deletedAt;
        this.mode = mode;
    }

    public UUID getId() {
        return id;
    }

    /** UUID Minecraft du propriétaire. */
    public UUID getAccount() {
        return account;
    }

    public String getName() {
        return name;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public State getState() {
        return state;
    }

    /** 0 si le profil n'est pas supprimé. */
    public long getDeletedAt() {
        return deletedAt;
    }

    /** Mode enregistré, vide s'il n'a jamais été choisi. Pour le mode appliqué : {@link ProfileAPI#getMode}. */
    public String getMode() {
        return mode;
    }

    public boolean isUsable() {
        return state == State.ACTIVE;
    }
}
