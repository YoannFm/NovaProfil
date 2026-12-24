# NovaProfil

Plusieurs profils de jeu indépendants par compte Minecraft, avec des modes de jeu configurables (Normal, Ironman, ou les tiens).

Un joueur ouvre `/profile`, crée un profil, et repart de zéro : autre inventaire, autre argent, autre progression. Il revient à l'ancien quand il veut et retrouve tout comme il l'avait laissé.

## Ce qui est séparé par profil

| Donnée | Condition |
|---|---|
| Inventaire, ender chest, vie, faim, expérience, effets | toujours |
| Statistiques Minecraft | `data.statistics` |
| Argent | `data.economy`, avec Vault |
| EcoSkills, EcoPets, EcoQuests, EcoCollections, EcoBits... | `data.eco`, avec eco |
| Permissions choisies, par exemple celles gagnées en quête | `data.permissions`, avec LuckPerms |

Les grades et les autres permissions restent communs au compte.

## Modes de jeu

Les modes se règlent dans `modes.yml`. Deux sont fournis, **Normal** et **Ironman**, et tu peux en ajouter d'autres. Pour chacun, tu choisis :

- les fonctions bloquées (bazaar, enchères) et les commandes bloquées ;
- avec quels modes il peut partager une île ;
- de qui il peut ramasser les objets au sol ;
- vers quels modes il peut être converti ;
- la permission nécessaire pour le choisir.

Le mode actif est aussi donné à LuckPerms comme contexte :

```
/lp group default permission set <permission> false profile-mode=ironman
```

## Installation

Il faut un serveur Spigot ou Paper. Versions visées : 1.17 à 26.x.

1. Mets le jar dans `plugins/` et démarre le serveur.
2. Règle `config.yml` et `modes.yml` dans `plugins/NovaProfil/`.
3. Tape `/novaprofil reload`. Le stockage et Redis demandent un redémarrage.

Vault, LuckPerms, PlaceholderAPI et eco sont facultatifs. Par défaut, un joueur déjà connu du serveur reçoit un premier profil qui garde ses données.

**Fais une sauvegarde du serveur avant la première installation.**

### Stockage et réseau

SQLite par défaut, sans rien à régler. Pour plusieurs serveurs, utilise MySQL ou MariaDB, avec un `server-id` différent sur chacun. Redis est facultatif et accélère le passage d'un serveur à l'autre.

## Commandes

| Commande | Effet | Permission |
|---|---|---|
| `/profile` (`/profil`, `/profiles`) | Ouvre le menu des profils | aucune |
| `/novaprofil list <joueur>` | Liste les profils d'un joueur | `novaprofil.admin` |
| `/novaprofil mode <joueur> <profil> <mode>` | Change le mode d'un profil (joueur connecté) | `novaprofil.admin` |
| `/novaprofil purge [confirm]` | Purge les profils supprimés depuis plus de `deletion.retention-days` jours | `novaprofil.admin` et `novaprofil.purge` |
| `/novaprofil reload` | Recharge la configuration | `novaprofil.admin` |

Autres permissions :

- `novaprofil.slots.<nombre>` : nombre de profils autorisés (2 par défaut) ;
- `novaprofil.modes.bypass` : ignore les fonctions, commandes et objets bloqués par le mode. Personne ne l'a par défaut, même pas les OP.

## Placeholders

Avec PlaceholderAPI :

| Placeholder | Valeur |
|---|---|
| `%novaprofil_name%` | Nom du profil |
| `%novaprofil_mode%` | Nom du mode |
| `%novaprofil_mode_id%` | Identifiant du mode |
| `%novaprofil_tag%` | Tag du mode |

## Compatibilité

Une île, une vente ou une enchère n'est propre au profil que si son plugin utilise l'API de NovaProfil. Les versions d'origine de SuperiorSkyblock2, DeluxeBazaar et DeluxeAuctions ne le font pas : il faut des versions adaptées, qui ne sont pas dans ce dépôt.

## API

```java
ProfileAPI api = Bukkit.getServicesManager().load(ProfileAPI.class);

Profile profile = api.getActiveProfile(player.getUniqueId());
if (profile != null && api.isFeatureBlocked(profile.getId(), "bazaar")) {
    // le mode de ce profil interdit le bazaar
}
```

`registerDataHandler(ProfileDataHandler)` permet à ton plugin de séparer ses propres données par profil. Appelle-le au démarrage, avant la connexion des joueurs.

## Compilation

JDK 11 ou plus, et Maven :

```
mvn package
```

Le jar est créé dans `target/`.
