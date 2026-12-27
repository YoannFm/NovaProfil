# Présentation

NovaProfil donne à chaque compte Minecraft plusieurs profils de jeu indépendants. Un joueur ouvre `/profile`, crée un profil et repart de zéro : autre inventaire, autre argent, autre progression. Il revient à l'ancien quand il veut et retrouve tout comme il l'avait laissé.

Chaque profil suit un mode de jeu : **Normal**, **Ironman**, ou ceux que vous ajoutez.

Cette documentation décrit la version @VERSION@. Les tableaux de réglages, de commandes, de permissions, de messages et d'API sont tirés directement des fichiers du plugin.

## Fonctionnalités clés

- Plusieurs profils par compte, avec un nombre d'emplacements réglé par permission.
- Inventaire, ender chest, vie, faim, expérience et effets toujours séparés.
- Argent, statistiques, plugins eco et permissions choisies séparés si vous le voulez.
- Modes de jeu en nombre libre : fonctions et commandes bloquées, partage d'île, ramassage d'objets.
- Un seul serveur avec SQLite, ou un réseau avec MySQL ou MariaDB, et Redis en option.
- Protection contre la duplication d'objets : un compte n'est ouvert que sur un serveur à la fois.
- Menus et messages modifiables.
- Une API pour séparer les données de vos propres plugins.

## Ce qui est séparé par profil

| Donnée | Condition |
|---|---|
| Inventaire, ender chest, vie, faim, expérience, effets | toujours |
| Dernière position | toujours enregistrée, utilisée selon `teleport.on-switch` |
| Statistiques Minecraft | `data.statistics` |
| Argent | `data.economy`, avec Vault |
| EcoSkills, EcoPets, EcoQuests, EcoCollections, EcoBits | `data.eco`, avec eco |
| Permissions choisies, par exemple celles gagnées en quête | `data.permissions`, avec LuckPerms |

Les grades et toutes les autres permissions restent communs au compte.

Une île, une vente ou une enchère n'est propre au profil que si son plugin utilise l'API de NovaProfil : voir le chapitre Intégrations.

## Compatibilité

| Élément | Prise en charge |
|---|---|
| Serveur | Spigot, Paper et Folia |
| Minecraft | versions visées : 1.17 à 26.x ; testé en jeu en 1.21.11 |
| Base de données | SQLite, MySQL, MariaDB |
| Facultatif | Vault, LuckPerms, PlaceholderAPI, eco, Redis |

Le chapitre Tests précise ce qui a été vérifié et ce qui ne l'a pas été.

## Support

Le code, les versions publiées et leurs notes sont sur [github.com/YoannFM/NovaProfil](https://github.com/YoannFM/NovaProfil). La liste des informations à joindre à une demande est à la fin du chapitre Dépannage.

# Licence et distribution

NovaProfil est sous licence GPL-3.0 : tout le monde peut l'utiliser, le modifier et le redistribuer, à condition de fournir le code source sous la même licence. Il est fourni sans garantie. Le texte complet est dans le fichier `LICENSE` du dépôt.

Les versions adaptées de SuperiorSkyblock2, DeluxeBazaar et DeluxeAuctions sont des projets séparés, non officiels, sous licence GPL-3.0 comme leurs originaux.

# Installation

## Prérequis

- Un serveur Spigot, Paper ou Folia.
- Un accès à Internet au premier démarrage : le serveur télécharge la bibliothèque Redis déclarée par le plugin.
- Pour un réseau : une base MySQL ou MariaDB accessible depuis tous les serveurs.

Sous Folia, le Vault d'origine ne se charge pas. Utilisez [Vault 1.7.3-folia](https://github.com/YoannFM/Vault/releases), ou un plugin d'économie qui sépare lui-même l'argent avec l'API.

## Mise en place

> Faites une sauvegarde complète du serveur avant la première installation.

1. Arrêtez le serveur.
2. Copiez `NovaProfil-@VERSION@.jar` dans `plugins/`.
3. Démarrez le serveur, puis réglez `config.yml` et `modes.yml` dans `plugins/NovaProfil/`.
4. Tapez `/novaprofil reload`, ou redémarrez si vous avez touché à un réglage qui le demande (voir Configuration).
5. Connectez-vous et tapez `/profile`.

## Joueurs déjà connus du serveur

Par défaut, un joueur déjà venu reçoit à sa connexion un premier profil, au nom tiré au hasard et dans le mode par défaut. Ce profil garde son UUID Minecraft, donc son inventaire, son argent et ce que les autres plugins ont rangé sous cet UUID.

Avec `profiles.migrate-existing-players: false`, le joueur crée lui-même son premier profil. Il garde ce qu'il porte et son argent, mais le profil a un nouvel UUID : les plugins qui rangent leurs données par profil ne retrouvent pas les anciennes.

## Fichiers créés

| Fichier | Contenu |
|---|---|
| `config.yml` | Réglages généraux, menu et messages |
| `modes.yml` | Modes de jeu |
| `profils.db` | Base SQLite, seulement avec `storage.type: SQLITE` |
| `recovery/` | Données d'un joueur que la base n'a pas pu enregistrer ; absent si tout va bien |

## Mise à jour

1. Arrêtez le serveur et faites une sauvegarde.
2. Remplacez l'ancien jar. Ne gardez pas les deux.
3. Redémarrez.

Les profils, `config.yml` et `modes.yml` de la 1.0.0 restent valables. En réseau, mettez tous les serveurs à jour en même temps.

## Désinstallation

Sans NovaProfil, chaque joueur garde seulement ce que portait son dernier profil chargé. Les autres profils restent dans la base et reviennent si vous réinstallez le plugin. Gardez donc la base et une sauvegarde.

# Configuration

Le fichier est `plugins/NovaProfil/config.yml`.

## Quand un réglage est pris en compte

| Réglage | Prise en compte |
|---|---|
| `profiles`, `name`, `display`, `restrictions`, `teleport`, `commands-on-load`, `menu`, `messages`, `data.permissions` | `/novaprofil reload` |
| `modes.yml` | `/novaprofil reload` |
| Durées de conservation (`deletion.retention-days`, `logs.retention-days`) | `/novaprofil reload` |
| `server-id`, `storage`, `redis` | redémarrage |
| `data.statistics`, `data.economy`, `data.economy-starting-balance`, `data.eco` | redémarrage |
| `deletion.automatic-purge` | redémarrage |

@CONFIG@

## Fichier modes.yml

@MODES_TOP@

## Réglages d'un mode

Les colonnes `normal` et `ironman` donnent les valeurs des deux modes livrés.

@MODES_KEYS@

## Menu des modes

@MODES_MENU@

# Fonctionnement

## Vie d'un profil

1. **Connexion.** Le serveur réserve le compte dans la base, puis lit ses profils.
2. **Chargement.** Le dernier profil utilisé est chargé. S'il n'y en a pas, le menu s'ouvre et le joueur doit en choisir ou en créer un.
3. **Jeu.** Le profil est sauvegardé à intervalle régulier, à la déconnexion et à l'arrêt du serveur.
4. **Changement.** Les données de l'ancien profil sont écrites et le nouveau est sélectionné en une seule opération, avant de toucher à l'inventaire.
5. **Suppression.** Le profil n'est plus accessible, mais ses données restent jusqu'à la purge.

Tant qu'aucun profil n'est chargé, le joueur est protégé et bloqué : il ne peut ni bouger, ni parler, ni interagir, ni ramasser d'objet, ni prendre de dégâts. Seule la commande `/profile` répond.

## Règles d'un changement de profil

Le changement est refusé dans ces cas :

- le joueur est mort ;
- il a combattu un autre joueur depuis moins de `profiles.combat-seconds` ;
- il a changé de profil depuis moins de `profiles.switch-cooldown-seconds` ;
- son grade ne donne plus accès au profil voulu ;
- un chargement est déjà en cours.

Supprimer le profil en cours suit les mêmes règles d'attente et de combat.

## Arrivée du joueur

| Situation | Destination |
|---|---|
| Changement de profil, `on-switch: SPAWN` | La commande `teleport.spawn-command`, sinon le spawn du monde principal |
| Changement de profil, `on-switch: LAST_POSITION` | La dernière position du profil |
| Connexion au même serveur | La dernière position du profil |
| Dernière position sur un autre serveur | Le joueur reste où il est arrivé |

Un plugin peut choisir lui-même la destination, par exemple l'île du joueur : voir `setDestinationHandled` dans l'API.

## Protection contre la perte et la duplication

- **Un seul serveur par compte.** Le compte est verrouillé par le serveur qui l'ouvre. Un serveur planté libère ses comptes après `storage.lock-seconds`.
- **Écriture d'abord.** L'inventaire ne change qu'une fois l'ancien profil enregistré.
- **Refus plutôt que perte.** Si un objet enregistré ne peut pas être relu, le chargement s'arrête, le joueur reste bloqué et rien n'est écrasé.
- **Base en panne.** Au démarrage, les connexions sont refusées. En cours de jeu, l'opération est réessayée toutes les 3 secondes.
- **Dernier recours.** Si la sauvegarde d'un joueur qui part échoue, ses données vont dans `recovery/`. Leur remise en place se fait à la main.

Après un plantage du serveur, le joueur retrouve sa dernière sauvegarde automatique.

## Emplacements

Le nombre de profils d'un joueur est la plus grande valeur entre `profiles.default-slots` et ses permissions `novaprofil.slots.<nombre>`. Il ne dépasse jamais le nombre d'emplacements de `menu.slots`, 7 dans le fichier livré.

Un joueur qui perd un grade ne perd aucun profil : les plus anciens restent accessibles, les autres sont verrouillés jusqu'au retour du grade.

# Modes de jeu

## Ce qu'un mode contrôle

- Les fonctions bloquées dans les plugins adaptés : `bazaar` et `auctions`.
- Les commandes bloquées, sous tous leurs noms.
- Les commandes que les autres ne peuvent pas utiliser sur ce joueur, comme `/pay` ou `/trade`.
- Les modes avec lesquels une île peut être partagée.
- Les profils dont il peut ramasser les objets jetés.
- Les modes vers lesquels il peut être converti.

Tout ce qui n'est pas écrit dans un mode est autorisé.

## Choix et changement

À la création, le joueur choisit parmi les modes que sa permission autorise. S'il n'y en a qu'un, le menu de choix ne s'affiche pas. Avec `choose-on-create: false`, le mode par défaut s'applique toujours.

Dans `/profile`, **Maj + clic gauche** sur un profil change son mode, si `convert-to` le permet. Dans le fichier livré, un Ironman peut devenir Normal, jamais l'inverse. Un administrateur n'est pas limité par `convert-to`.

Le changement est refusé si le profil partage une île avec des joueurs que le nouveau mode n'accepte pas. Ce contrôle demande la version adaptée de SuperiorSkyblock2.

## Partage d'île

Les deux profils doivent s'accepter. Un Ironman réglé sur `island: IRONMAN` ne rejoint donc pas l'île d'un profil Normal, même si Normal accepte tout le monde.

| Valeur | Sens |
|---|---|
| `ALL` | Tout le monde |
| `SOLO` | Personne |
| `IRONMAN` ou `[ironman, normal]` | Ces modes seulement |

## Objets jetés

Un objet jeté garde la trace du profil qui l'a jeté. `pickup` décide qui peut le ramasser, avec les mêmes valeurs. Le profil qui a jeté l'objet peut toujours le reprendre.

> Cette règle ne concerne que les objets jetés à la main. Les objets laissés par un joueur mort et ceux rangés dans un coffre ne sont pas suivis.

## Permission de contournement

`novaprofil.modes.bypass` ignore les fonctions, commandes et objets bloqués, mais pas la règle d'île. Personne ne l'a par défaut, pas même les opérateurs. Attention à `*` : dans LuckPerms, cette permission donne aussi `novaprofil.modes.bypass`.

# Permissions

@PERMISSIONS@

Exemple avec LuckPerms, pour donner cinq profils au groupe `vip` :

```
/lp group vip permission set novaprofil.slots.5 true
```

Chaque mode peut aussi demander sa propre permission, avec le nom de votre choix : réglage `permission` de `modes.yml`.

# Commandes

## Toutes les commandes

@COMMANDS@

## /profile

Ouvre le menu des profils. Réservée aux joueurs.

| Action | Effet |
|---|---|
| Clic gauche sur un profil | Jouer avec ce profil |
| Clic droit sur un profil | Le supprimer, après confirmation |
| Maj + clic gauche sur un profil | Changer son mode, si c'est permis |
| Clic sur un emplacement libre | Créer un profil |

Si le joueur doit écrire un nom, il le tape dans le chat. Il écrit `annuler` pour revenir au menu.

## /novaprofil list

```
/novaprofil list Steve
```

Fonctionne aussi pour un joueur déconnecté, s'il est déjà venu depuis l'installation. Les états possibles sont `ACTIVE`, `DELETED` et `PURGED`.

## /novaprofil mode

```
/novaprofil mode Steve Dragon normal
```

Le joueur doit être connecté à ce serveur, avec ses profils chargés. Le nom du profil et l'identifiant du mode ne tiennent pas compte des majuscules.

## /novaprofil purge

```
/novaprofil purge
/novaprofil purge confirm
```

La première commande affiche seulement le nombre de profils concernés. La seconde efface leurs données.

> La purge est définitive. Un profil purgé ne peut plus être récupéré, sauf depuis une sauvegarde.

## /novaprofil reload

Relit `config.yml` et `modes.yml`. Si `modes.yml` contient une erreur, les anciens modes restent actifs et la console indique le problème.

# Intégrations

## Vault

Avec `data.economy: true`, le solde Vault est échangé à chaque changement de profil. Un nouveau profil commence avec `data.economy-starting-balance`. L'argent reçu hors ligne va au dernier profil sélectionné.

En réseau, l'économie doit être commune à tous les serveurs.

## eco

Avec `data.eco: true`, les plugins eco rangent leurs données sous l'identifiant du profil. Rien n'est copié au changement. La version 2026.49 d'eco est conseillée. Avec une version trop ancienne, ces données restent communes et la console le signale.

L'argent d'EcoBits suit `data.eco`, et son solde de départ se règle dans EcoBits.

## LuckPerms

**Mode de jeu.** NovaProfil donne à LuckPerms le contexte `profile-mode`, qui contient le mode du profil actif :

```
/lp group default permission set <permission> false profile-mode=ironman
/lp group default meta setprefix 10 "&7[Ironman] " profile-mode=ironman
```

**Permissions par profil.** Écrivez dans `data.permissions` celles qui doivent suivre le profil. `*` remplace n'importe quoi :

```yaml
data:
  permissions: ['shopsword', 'quete.*']
```

Seules les permissions données directement au joueur sont concernées. Les grades ne sont jamais échangés.

## PlaceholderAPI

| Placeholder | Valeur |
|---|---|
| `%novaprofil_name%` | Nom du profil |
| `%novaprofil_mode%` | Nom du mode |
| `%novaprofil_mode_id%` | Identifiant du mode |
| `%novaprofil_tag%` | Tag du mode |

Ils donnent un texte vide si le joueur n'a pas de profil. Ceux du mode sont vides aussi quand les modes sont désactivés.

## Îles, bazaar et enchères

Les versions d'origine de ces plugins ne connaissent pas les profils. Utilisez les versions adaptées :

| Plugin | Version adaptée | Original |
|---|---|---|
| SuperiorSkyblock2 | [YoannFM/SuperiorSkyblock2](https://github.com/YoannFM/SuperiorSkyblock2/tree/novaprofil) | [BG-Software-LLC](https://github.com/BG-Software-LLC/SuperiorSkyblock2) |
| DeluxeBazaar | [YoannFM/DeluxeBazaar](https://github.com/YoannFM/DeluxeBazaar/tree/novaprofil) | [sedatcakmak](https://github.com/sedatcakmak/DeluxeBazaar) |
| DeluxeAuctions | [YoannFM/DeluxeAuctions](https://github.com/YoannFM/DeluxeAuctions/tree/novaprofil) | [sedatcakmak](https://github.com/sedatcakmak/DeluxeAuctions) |

La version de SuperiorSkyblock2 change aussi la banque et les améliorations d'île : voir son [MODIFICATIONS.md](https://github.com/YoannFM/SuperiorSkyblock2/blob/novaprofil/MODIFICATIONS.md).

# Guide admin

## Choisir le stockage

| Type | Quand le choisir |
|---|---|
| `SQLITE` | Un seul serveur. Rien à régler. |
| `MYSQL`, `MARIADB` | Plusieurs serveurs, ou une base déjà en place. |

Le plugin ne copie pas les données d'un type à l'autre : choisissez avant d'ouvrir le serveur. Une faute dans `storage.type` empêche NovaProfil de démarrer, et les joueurs jouent alors sans profil. Lisez toujours la console après un changement.

## Mettre en place un réseau

1. Créez une base MySQL ou MariaDB vide.
2. Mettez le même jar et les mêmes `config.yml` et `modes.yml` sur chaque serveur.
3. Réglez `storage.type`, `host`, `database`, `username` et `password`.
4. Donnez un `server-id` **différent** à chaque serveur.
5. Si vous avez Redis, activez-le avec le même `channel` partout.
6. Redémarrez tous les serveurs.

Points à respecter :

- **La même version de Minecraft partout.** Un réseau qui mélange Spigot, Paper et Folia demande la 1.21.5 ou plus. Entre deux versions différentes, un joueur peut rester bloqué au chargement, sans rien perdre.
- **Des horloges à l'heure.** Les verrous comparent l'heure des serveurs. Utilisez la synchronisation automatique (NTP).
- **Une économie commune** à tous les serveurs.

Redis est facultatif. Sans lui, l'arrivée sur un autre serveur peut prendre environ une seconde de plus, et les profils créés ou supprimés ailleurs sont connus plus tard.

## Nommer les serveurs automatiquement

`server-id` accepte des variables d'environnement ou des propriétés Java :

```yaml
server-id: "island-${MON_ID}"
```

S'il est vide, NovaProfil lit `-Dnova.server-id`, puis la variable `NOVA_SERVER_ID`. Si une variable manque, le serveur prend un nom au hasard (`auto-` suivi de 8 caractères) et l'écrit dans la console. Dans ce cas, la dernière position des joueurs n'est pas retrouvée après un redémarrage.

## Sauvegardes

- Avec SQLite, sauvegardez `profils.db` serveur arrêté.
- Avec MySQL ou MariaDB, sauvegardez les quatre tables `novaprofil_`.
- Sauvegardez en même temps les données des autres plugins : une île ou une vente renvoie à l'identifiant d'un profil.

## Suppression et purge

Un profil supprimé garde ses données `deletion.retention-days` jours, 180 par défaut. Ensuite, la purge peut les effacer, à la main ou à chaque démarrage. Son identifiant est conservé pour ne jamais être réutilisé.

Il n'existe pas de commande pour restaurer un profil supprimé. Avant la purge, ses données sont encore dans la base.

## Journal

La table `novaprofil_logs` garde la date, le serveur, l'action, l'auteur, le compte et le profil. La purge efface les lignes de plus de `logs.retention-days` jours, 360 par défaut.

| Action | Sens |
|---|---|
| `CREATE`, `SELECT`, `DELETE`, `MODE`, `PURGE` | Création, sélection, suppression, changement de mode, purge |
| `SAVE_ERROR`, `LOAD_ERROR`, `CREATE_ERROR`, `MODE_ERROR`, `STORAGE_ERROR` | Échec d'une opération, détaillé dans la console |
| `LOCK_LOST` | Compte ouvert par un autre serveur ; le joueur est expulsé sans sauvegarde |

## Tables de la base

| Table | Contenu |
|---|---|
| `novaprofil_accounts` | Comptes, profil sélectionné et verrou |
| `novaprofil_profiles` | Profils, états, dates et modes |
| `novaprofil_data` | Données de chaque profil |
| `novaprofil_logs` | Journal |

# API développeur

## Accès

L'API est un service Bukkit. Ajoutez `NovaProfil` au `softdepend` ou au `depend` de votre plugin.

```java
ProfileAPI api = Bukkit.getServicesManager().load(ProfileAPI.class);

Profile profile = api.getActiveProfile(player.getUniqueId());
if (profile != null && api.isFeatureBlocked(profile.getId(), "bazaar")) {
    player.sendMessage("Ton mode interdit le bazaar.");
}
```

`load` renvoie `null` si NovaProfil n'est pas installé ou n'a pas démarré.

Rangez vos données sous `profile.getId()`. Le nom d'un profil n'est pas un identifiant.

## Méthodes de ProfileAPI

Les lectures se font en mémoire et peuvent être appelées depuis n'importe quel thread.

@API@

## Classe Profile

| Méthode | Valeur |
|---|---|
| `getId()` | Identifiant permanent du profil |
| `getAccount()` | UUID Minecraft du propriétaire |
| `getName()` | Nom, vide après une purge |
| `getCreatedAt()`, `getDeletedAt()` | Dates en millisecondes ; 0 si le profil n'est pas supprimé |
| `getState()` | `ACTIVE`, `DELETED` ou `PURGED` |
| `getMode()` | Mode enregistré ; pour le mode appliqué, utilisez `ProfileAPI.getMode` |
| `isUsable()` | Vrai si le profil est actif |

## Évènement ProfileEvent

@EVENTS@

Pendant `SELECT`, appelez `setDestinationHandled(true)` si votre plugin téléporte lui-même le joueur :

```java
@EventHandler
public void onProfile(ProfileEvent event) {
    if (event.getType() == ProfileEvent.Type.SELECT) {
        Player player = Bukkit.getPlayer(event.getProfile().getAccount());
        // téléportez le joueur vers son île, puis :
        event.setDestinationHandled(true);
    }
}
```

## Évènement ProfileModeEvent

Appelé avant un changement de mode. L'annuler refuse le changement. `getProfile()` donne le profil dans son ancien mode et `getNewMode()` l'identifiant du nouveau.

## Séparer vos propres données

Enregistrez un `ProfileDataHandler` au démarrage de votre plugin, avant la connexion des joueurs :

```java
public final class ManaHandler implements ProfileDataHandler {
    private final Map<UUID, Integer> mana = new ConcurrentHashMap<>();

    @Override
    public String key() {
        return "monplugin-mana";
    }

    @Override
    public boolean external() {
        return false;
    }

    @Override
    public String save(Player player) {
        return String.valueOf(mana.getOrDefault(player.getUniqueId(), 0));
    }

    @Override
    public void load(Player player, String data) {
        mana.put(player.getUniqueId(), data == null ? 0 : Integer.parseInt(data));
    }
}
```

```java
api.registerDataHandler(new ManaHandler());
```

- `key()` : unique, stable, 64 caractères au plus. `location` est réservé.
- `external()` : `true` si votre plugin garde déjà ces données sous l'UUID du compte. Elles sont alors échangées seulement au changement de profil, jamais à la reconnexion.
- `load(player, null)` : profil neuf, remettez tout à zéro.
- En cas d'échec, lancez une exception : le joueur reste bloqué et rien n'est écrasé.

## Folia

Sous Folia, `ProfileDataHandler` est appelé sur le thread du joueur. Les évènements arrivent sur le thread du joueur ou sur le thread global, il n'y a pas de thread principal unique.

# Dépannage et questions fréquentes

## Problèmes courants

| Ce que vous voyez | Cause probable | Que faire |
|---|---|---|
| « Profils indisponibles pour le moment » à la connexion | Base inaccessible au démarrage | Corrigez `storage`, puis redémarrez |
| « NovaProfil n'a pas démarré, voir la console » | Même cause | Lisez la première erreur de la console |
| Le joueur reste sur « Chargement de ton profil » | Compte encore verrouillé par un autre serveur, ou base lente | Attendez `storage.lock-seconds` ; vérifiez les `server-id` et l'heure des serveurs |
| « Une erreur est survenue. Rien n'a été perdu » | Une donnée n'a pas pu être relue | Cherchez « Chargement du profil » dans la console |
| « Item saved by Paper with another Minecraft version » en console | Versions de Minecraft différentes dans le réseau | Mettez la même version partout |
| « Ton profil a été chargé sur un autre serveur » | Le compte a changé de serveur | Vérifiez que chaque `server-id` est différent |
| « server-id vide, ou variable absente » en console | Nom de serveur non fourni | Donnez la variable, ou écrivez un nom fixe |
| « eco est trop ancien » en console | Version d'eco sans séparation | Mettez eco à jour |

## Questions fréquentes

**Un joueur peut-il renommer un profil ?** Non, cette version ne le propose pas.

**Comment empêcher les Ironman d'utiliser le bazaar ?** C'est déjà le cas dans `modes.yml`, avec la version adaptée de DeluxeBazaar. Avec la version d'origine, ajoutez ses commandes à `blocked-commands`.

**Un administrateur Ironman passe quand même les blocages. Pourquoi ?** Il a `novaprofil.modes.bypass`, souvent par la permission `*`. Refusez-la dans LuckPerms :

```
/lp user <joueur> permission set novaprofil.modes.bypass false
```

**Pourquoi un objet d'accueil manque-t-il sur un nouveau profil ?** Le plugin qui le donne pense l'avoir déjà donné au joueur. Utilisez `commands-on-load` : l'exemple pour ItemJoin est dans `config.yml`.

**Puis-je désactiver les modes ?** Oui, avec `enabled: false` dans `modes.yml`. Les modes déjà choisis restent enregistrés.

**Que devient l'île d'un profil supprimé ?** Avec la version adaptée de SuperiorSkyblock2, elle est démantelée pour tous ses membres. Le menu de confirmation le dit au joueur.

## Limites connues

- Les données de CMI, et les monnaies autres que Vault et EcoBits, restent communes à tous les profils.
- Un arrêt brutal dans la seconde qui suit un changement peut laisser les permissions LuckPerms de l'ancien profil.
- Le menu de choix montre 53 modes au plus.
- Les réponses de `/novaprofil` sont en français et ne se modifient pas.

## Demander de l'aide

Joignez :

- la version de NovaProfil, du serveur et de Minecraft ;
- la première erreur de la console, en entier ;
- `config.yml` et `modes.yml`, **sans les mots de passe** ;
- le résultat de `/novaprofil list <joueur>` si un seul joueur est touché.

# Changelog

## Version 1.1.0

- Prise en charge de Folia.
- Réseaux qui mélangent Spigot, Paper et Folia, avec la même version de Minecraft.
- Variables dans `server-id`, et nom donné par `NOVA_SERVER_ID` ou `-Dnova.server-id`.
- Nom au hasard si une variable manque, pour que deux serveurs n'aient jamais le même nom par oubli.
- README : liens vers les versions adaptées des autres plugins.

## Version 1.0.0

Première version publiée : profils, modes de jeu, stockage SQLite, MySQL et MariaDB, Redis, intégrations Vault, eco, LuckPerms et PlaceholderAPI, et API.

# Cas d'usage pas à pas

## Donner plus de profils à un grade

1. Donnez la permission au groupe :

```
/lp group vip permission set novaprofil.slots.4 true
```

2. Demandez au joueur de rouvrir `/profile`. Deux nouveaux emplacements sont libres.

## Ajouter un mode Hardcore sans échange

1. Dans `modes.yml`, sous `modes:`, ajoutez :

```yaml
  hardcore:
    name: '&4Hardcore'
    tag: '&4[HC] &f'
    permission: 'monserveur.mode.hardcore'
    convert-to: [normal]
    island: SOLO
    pickup: SOLO
    blocked-features: [bazaar, auctions]
    blocked-commands: [ah, trade, pay]
    blocked-commands-from-others: [trade, pay]
    item:
      slot: 13
      material: NETHERITE_SWORD
      name: '&4Hardcore'
      lore: ['&7Seul contre tous.']
```

2. Tapez `/novaprofil reload`.
3. Donnez `monserveur.mode.hardcore` aux joueurs concernés.

## Garder les permissions de quête par profil

1. Notez la permission donnée par la quête, par exemple `quete.epee`.
2. Dans `config.yml`, écrivez `permissions: ['quete.*']` sous `data:`.
3. Tapez `/novaprofil reload`.
4. Terminez la quête sur un profil, puis changez de profil : la permission disparaît, et revient avec le premier profil.

## Redonner un objet à chaque chargement

```yaml
commands-on-load: ['itemjoin get SkyblockProfile {player}']
```

La commande est lancée par la console à chaque connexion et à chaque changement de profil.

## Interdire le changement en combat

```yaml
profiles:
  combat-seconds: 15
  switch-cooldown-seconds: 30
```

Après `/novaprofil reload`, un joueur attend 15 secondes après un combat contre un joueur, et 30 secondes entre deux changements.

## Afficher le profil dans le chat ou la liste des joueurs

Deux possibilités :

- mettez `%novaprofil_tag%` et `%novaprofil_name%` dans votre plugin de chat ou de liste, avec PlaceholderAPI ;
- mettez `display.change-minecraft-name: true` : le nom affiché devient celui du profil, au format `display-format`.

# Tests

## Ce qui a été vérifié

La version 1.1.0 a été testée le 27 décembre 2026 sur de vrais serveurs Minecraft 1.21.11, avec des joueurs simulés, Vault et NovaEssentials.

| Test | Résultat |
|---|---|
| Folia seul | 42 vérifications sur 42 |
| Paper seul | 42 sur 42 |
| Réseau Folia + Paper, avec Velocity, MariaDB et Redis | 49 sur 49 |
| Réseau Spigot + Folia, avec Velocity, MariaDB et Redis | 49 sur 49 |
| Folia : nom de serveur au hasard, changement après une mort, arrêt avec un joueur connecté | 20 sur 20 |

Les 29 tests automatiques du code réussissent aussi.

## Ce qui n'a pas été vérifié

- Les versions de Minecraft autres que la 1.21.11.
- Un grand nombre de joueurs en même temps.
- En jeu avec les versions adaptées de SuperiorSkyblock2, DeluxeBazaar et DeluxeAuctions, avec LuckPerms ou avec les plugins eco.

## Contrôle avant ouverture

Faites ces essais sur une copie de votre serveur :

1. Connectez un ancien joueur. Il garde son inventaire et son argent.
2. Créez un second profil. L'inventaire est vide et le solde est celui de départ.
3. Prenez un objet, changez de profil, revenez. L'objet est toujours là, une seule fois.
4. Arrêtez le serveur avec un joueur connecté, redémarrez. Il retrouve tout.
5. Sur un profil Ironman, essayez le bazaar, les enchères et `/pay`. Tout est refusé.
6. Gagnez une permission de quête, changez de profil. Elle ne suit pas, si elle est dans `data.permissions`.
7. En réseau, changez de serveur. Le même profil se charge.
8. Supprimez un profil de test. Son île est démantelée.

# Textes du plugin

Les codes `&a`, `&7`... donnent la couleur. Les mots entre accolades sont remplacés par le plugin. Gardez-les.

## Messages de config.yml

@MESSAGES@

## Messages de modes.yml

@MODE_MESSAGES@

# Synthèse

| À retenir | |
|---|---|
| Ouvrir les profils | `/profile` |
| Administrer | `/novaprofil list`, `mode`, `purge`, `reload` |
| Régler | `config.yml` et `modes.yml`, puis `/novaprofil reload` |
| Redémarrer pour | `server-id`, `storage`, `redis`, `data` (sauf `data.permissions`) |
| Plus de profils | `novaprofil.slots.<nombre>` |
| Un seul serveur | SQLite, rien à régler |
| Plusieurs serveurs | MySQL ou MariaDB, un `server-id` différent, la même version de Minecraft |
| Îles, bazaar, enchères | versions adaptées obligatoires |
| Avant toute mise à jour | une sauvegarde complète |

Ce document existe en français, la seule langue des textes livrés avec NovaProfil @VERSION@.
