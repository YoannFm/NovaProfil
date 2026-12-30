# NovaProfil

Plusieurs profils de jeu indépendants par compte Minecraft, avec des modes de jeu configurables (Normal, Ironman, ou les tiens).

Un joueur ouvre `/profile`, crée un profil, et repart de zéro : autre inventaire, autre argent, autre progression. Il revient à l'ancien quand il veut et retrouve tout comme il l'avait laissé.

Documentation complète : [PDF](docs/pdf/NovaProfil%20-%20Documentation%20complete.pdf).

## Ce qui est séparé par profil

| Donnée | Condition |
|---|---|
| Inventaire, ender chest, vie, faim, expérience, effets | toujours |
| Statistiques Minecraft | `data.statistics` |
| Argent | `data.economy`, avec Vault |
| EcoSkills, EcoPets, EcoQuests, EcoCollections, EcoBits... | `data.eco`, avec eco |
| Aurora, AuroraQuests, AuroraCollections... | `data.aurora`, avec une version d'Aurora qui connaît les profils |
| Permissions choisies, par exemple celles gagnées en quête | `data.permissions`, avec LuckPerms |

Les grades et les autres permissions restent communs au compte.

Un profil supprimé est gardé `deletion.retention-days` jours (180 par défaut). Aurora efface tout de suite ses propres données : pour les garder, mets `profiles.delete-data-with-profile: false` dans sa configuration. Elles ne sont alors jamais effacées, même après la purge.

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

Il faut un serveur Spigot, Paper ou Folia. Versions visées : 1.17 à 26.x.

1. Mets le jar dans `plugins/` et démarre le serveur.
2. Règle `config.yml` et `modes.yml` dans `plugins/NovaProfil/`.
3. Tape `/novaprofil reload`. Le stockage et Redis demandent un redémarrage.

Sous Folia, le Vault d'origine ne se charge pas : prends [Vault 1.7.3-folia](https://github.com/YoannFM/Vault/releases), ou un plugin d'économie qui sépare l'argent lui-même avec l'API (NovaEssentials le fait).

Vault, LuckPerms, PlaceholderAPI, eco et Aurora sont facultatifs. Par défaut, un joueur déjà connu du serveur reçoit un premier profil qui garde ses données.

**Fais une sauvegarde du serveur avant la première installation.**

### Stockage et réseau

SQLite par défaut, sans rien à régler. Pour plusieurs serveurs, utilise MySQL ou MariaDB, avec un `server-id` différent sur chacun (vide = nom donné au démarrage par la variable `NOVA_SERVER_ID` ou `-Dnova.server-id`). Redis est facultatif et accélère le passage d'un serveur à l'autre.

Spigot, Paper et Folia peuvent être mélangés dans un même réseau, avec la même version de Minecraft partout (1.21.5 et plus). Avec deux versions différentes, le joueur peut rester bloqué au chargement (sans rien perdre).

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

Une île, une vente ou une enchère n'est propre au profil que si son plugin utilise l'API de NovaProfil. Les versions d'origine de SuperiorSkyblock2, DeluxeBazaar et DeluxeAuctions ne le font pas : utilise ces versions adaptées, non officielles et sous licence GPL-3.0 comme les originaux.

| Plugin | Version adaptée | Original |
|---|---|---|
| SuperiorSkyblock2 | [YoannFM/SuperiorSkyblock2](https://github.com/YoannFM/SuperiorSkyblock2/tree/novaprofil) | [BG-Software-LLC](https://github.com/BG-Software-LLC/SuperiorSkyblock2) |
| DeluxeBazaar | [YoannFM/DeluxeBazaar](https://github.com/YoannFM/DeluxeBazaar/tree/novaprofil) | [sedatcakmak](https://github.com/sedatcakmak/DeluxeBazaar) |
| DeluxeAuctions | [YoannFM/DeluxeAuctions](https://github.com/YoannFM/DeluxeAuctions/tree/novaprofil) | [sedatcakmak](https://github.com/sedatcakmak/DeluxeAuctions) |

Le fork de SuperiorSkyblock2 change aussi la banque et les améliorations d'île : voir son [MODIFICATIONS.md](https://github.com/YoannFM/SuperiorSkyblock2/blob/novaprofil/MODIFICATIONS.md).

## API

```java
ProfileAPI api = Bukkit.getServicesManager().load(ProfileAPI.class);

Profile profile = api.getActiveProfile(player.getUniqueId());
if (profile != null && api.isFeatureBlocked(profile.getId(), "bazaar")) {
    // le mode de ce profil interdit le bazaar
}
```

`registerDataHandler(ProfileDataHandler)` permet à ton plugin de séparer ses propres données par profil. Appelle-le au démarrage, avant la connexion des joueurs.

`registerLoreProvider(Function<Profile, List<String>>)` ajoute des lignes sous chaque profil du menu `/profile` (depuis la 1.2.0).

## Compilation

JDK 11 ou plus, et Maven :

```
mvn package
```

Le jar est créé dans `target/`.

## Licence

Copyright (C) 2026 YoannFM (NovaDev)

NovaProfil est sous licence [GPL-3.0](LICENSE) : tout le monde peut l'utiliser, le modifier et le redistribuer, à condition de fournir le code source sous la même licence. Il est fourni sans garantie.
