package fr.novadev.novaprofil.api;

import org.bukkit.entity.Player;

/** Données d'un joueur à séparer par profil. Appelé sur le thread principal ; sous Folia, sur celui du joueur. */
public interface ProfileDataHandler {

    /** Clé unique et stable, 64 caractères au plus. */
    String key();

    /**
     * Vrai si un autre plugin garde déjà ces données sous l'UUID du compte (argent, métiers...).
     * Elles sont alors échangées seulement au changement de profil, jamais à la reconnexion,
     * pour ne pas effacer ce que le joueur a reçu hors ligne.
     */
    boolean external();

    /** Données actuelles du joueur, ou null s'il n'y a rien à garder. */
    String save(Player player) throws Exception;

    /**
     * Remplace les données du joueur ; null veut dire profil neuf : tout remettre à zéro.
     * Doit lever une exception en cas d'échec : le joueur reste bloqué et rien n'est écrasé.
     */
    void load(Player player, String data) throws Exception;
}
