package fr.novadev.novaprofil;

import fr.novadev.novaprofil.api.Profile;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

final class Account {

    final UUID id;
    final String name;
    /** Le joueur était déjà venu sur le serveur avant l'installation de NovaProfil. */
    final boolean legacy;
    /** Dernier profil sélectionné. */
    volatile UUID active;
    /** Profil auquel appartiennent les données gardées par les autres plugins (argent...). */
    volatile UUID live;
    /** Tous les profils, supprimés compris, du plus ancien au plus récent. */
    final List<Profile> profiles = new CopyOnWriteArrayList<>();

    Account(UUID id, String name, boolean legacy, UUID active, UUID live) {
        this.id = id;
        this.name = name;
        this.legacy = legacy;
        this.active = active;
        this.live = live;
    }

    Profile find(UUID profileId) {
        for (Profile profile : profiles)
            if (profile.getId().equals(profileId))
                return profile;
        return null;
    }
}
