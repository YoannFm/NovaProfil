package fr.novadev.novaprofil.api;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * API de NovaProfil, à récupérer avec {@code Bukkit.getServicesManager().load(ProfileAPI.class)}.
 * Toutes les lectures se font en mémoire et peuvent être appelées depuis n'importe quel thread.
 */
public interface ProfileAPI {

    /** Profil chargé sur ce serveur, ou null (joueur absent, en chargement ou sans profil). */
    Profile getActiveProfile(UUID account);

    /** Dernier profil sélectionné, même hors ligne, ou null. */
    Profile getSelectedProfile(UUID account);

    /** Profil par son UUID, y compris supprimé ou purgé, ou null s'il est inconnu. */
    Profile getProfile(UUID profileId);

    /** Profils utilisables d'un compte, du plus ancien au plus récent. */
    List<Profile> getProfiles(UUID account);

    boolean isSameAccount(UUID profileA, UUID profileB);

    /** Identifiant du mode appliqué à ce profil (modes.yml), ou null si les modes sont désactivés. */
    String getMode(UUID profileId);

    /** Vrai si le mode du profil interdit cette fonction (blocked-features de modes.yml), par exemple « bazaar ». */
    boolean isFeatureBlocked(UUID profileId, String feature);

    /** Faux si la configuration l'interdit : profils du même compte, ou modes qui ne s'acceptent pas. */
    boolean canShareIsland(UUID profileA, UUID profileB);

    /** Comme {@link #canShareIsland(UUID, UUID)}, si {@code profile} avait le mode {@code mode}. */
    boolean canShareIslandAs(UUID profile, String mode, UUID other);

    /** Faux si les deux profils sont du même compte et que la configuration l'interdit. */
    boolean canInvite(UUID inviterProfile, UUID targetProfile);

    /** Ajoute des données à séparer par profil. À appeler au démarrage, avant la connexion des joueurs. */
    void registerDataHandler(ProfileDataHandler handler);

    /**
     * Ajoute des lignes sous chaque profil du menu (codes couleur `&` acceptés). Appelé à chaque ouverture du menu,
     * sur le thread du joueur : la fonction doit répondre depuis la mémoire. Liste vide = rien à afficher.
     */
    void registerLoreProvider(Function<Profile, List<String>> provider);
}
