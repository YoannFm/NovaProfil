package fr.novadev.novaprofil;

import org.bukkit.entity.Player;

/** Joueur connecté. Modifié sur le thread du joueur ; sous Folia, d'autres threads le lisent. */
final class Session {

    enum State {
        /** Attente du verrou ou lecture du compte. */
        LOADING,
        /** Aucun profil utilisable : le joueur doit en choisir ou en créer un. */
        WAITING,
        /** Création, changement ou suppression en cours. */
        BUSY,
        /** Seul état où le joueur peut jouer et où ses données sont sauvegardées. */
        READY,
        /** Chargement impossible : bloqué jusqu'à la reconnexion, rien n'est écrit. */
        ERROR
    }

    final Player player;
    volatile State state = State.LOADING;
    volatile Account account;
    /** Le prochain message du joueur est le nom d'un profil. */
    volatile boolean naming;
    volatile Menus.Menu openMenu;
    /** BUSY, mais le joueur porte encore les données de son profil actif : elles sont à sauvegarder s'il part. */
    volatile boolean saveOnQuit;
    volatile long lastSwitch;
    volatile long lastCombat;

    Session(Player player) {
        this.player = player;
    }
}
