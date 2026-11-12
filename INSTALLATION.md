# PvPDuels 1.4.0

Plugin de duels 1v1 pour **Paper 1.21.11 et Java 21**.

## Installation sur un seul serveur Paper

1. Arrête le serveur. Retire l’ancien JAR du dossier `plugins/` et garde le dossier `plugins/PvPDuels/` avec tes données.
2. Place `PvPDuels-1.4.0.jar` dans `plugins/`, puis démarre le serveur.
3. Au premier lancement, le kit `classic` est créé. Configure une arène avant de jouer.

## Installation sur Velocity

Prévois trois instances Java 21 ou supérieure. Les deux serveurs de jeu utilisent Paper 1.21.11. Mets à jour les deux JAR et redémarre les trois instances ensemble. Le pont 1.4.0 accepte toutes les valeurs de manches de 1 à 255.

| Instance | Fichier dans `plugins/` | Rôle |
| --- | --- | --- |
| Velocity | `PvPDuels-Velocity-1.4.0.jar` | Envoie les joueurs aux arènes et les ramène au lobby |
| Paper `spawn-duel` | `PvPDuels-1.4.0.jar` | Accueil, `/duel`, invitations, dispositions de kits et statistiques |
| Paper `duel` | `PvPDuels-1.4.0.jar` | Arènes et combats |

### Proxy

Ajoute les deux entrées à la section `[servers]` existante de `velocity.toml`. Remplace les adresses par les IP et ports des serveurs Paper **joignables depuis Velocity**. Sur Reviactyl, les instances peuvent être dans des conteneurs distincts. Utilise alors les adresses de ton réseau et les allocations prévues pour ces serveurs.

```toml
player-info-forwarding-mode = "modern"

[servers]
spawn-duel = "10.0.0.10:25571"
duel = "10.0.0.11:25572"
try = ["spawn-duel"]
```

Garde les autres serveurs, routes et domaines de ton proxy si tu les utilises. La ligne `try` de l’exemple convient à un proxy dédié aux duels. Retire les entrées `[forced-hosts]` qui pointent vers un ancien nom supprimé. Si tes deux serveurs portent d’autres noms dans Velocity, renseigne-les dans `plugins/pvpduels-velocity/config.properties` sur le proxy.

```properties
lobby=spawn-duel
arena=duel
```

### Deux serveurs Paper

Sur chaque Paper, utilise `online-mode=false` dans `server.properties`, `settings.bungeecord: false` dans `spigot.yml` et active le transfert moderne dans `config/paper-global.yml`. La valeur `proxies.velocity.online-mode` doit correspondre au réglage `online-mode` du **proxy**.

```yaml
proxies:
  velocity:
    enabled: true
    online-mode: true
    secret: "VALEUR_DE_FORWARDING_SECRET"
```

Utilise le contenu du fichier `forwarding.secret` de Velocity et garde ce secret privé. Restreins l’accès réseau aux ports Paper à Velocity. Les joueurs se connectent à l’adresse du proxy. Le pont utilise les connexions Minecraft existantes.

Sur **spawn-duel**, règle `plugins/PvPDuels/config.yml` ainsi.

```yaml
network:
  role: lobby
  arena-names: [forge]
```

Sur **duel**, règle le même fichier ainsi.

```yaml
network:
  role: arena
```

Crée les cartes et les arènes avec `/duelarena` sur **duel**. Pour y aller pour la configuration, utilise `/server duel` depuis Velocity. Renseigne ensuite leurs identifiants dans `arena-names` sur le lobby pour les afficher dans le menu. La sélection **Automatique** fonctionne même avec une liste vide. Le serveur **duel** vérifie la disponibilité réelle de l’arène après le transfert. Si l’arène est occupée, fermée ou incompatible avec le kit ou le nombre de manches, le pont ramène les joueurs au lobby. Les règles sont vérifiées sur le serveur d’arènes à l’arrivée.

Si tu migres une installation, place ton `arenas.yml` sur **duel**, garde ton `profiles.yml` sur **spawn-duel** et copie le même `kits.yml` sur les deux Paper. Recopie le fichier et redémarre les Paper après avoir modifié des kits personnalisés pour que leur contenu et les dispositions correspondent.

Après avoir redémarré les trois instances, connecte deux joueurs à **spawn-duel**. Lance `/duel <joueur>` et accepte le défi. Velocity envoie les deux joueurs à **duel**, puis les ramène à **spawn-duel** à la fin du match ou en cas de forfait. La réapparition manuelle s’applique aux manches intermédiaires. À la dernière élimination, le serveur tente la réapparition automatiquement avant le retour au lobby. En mode réseau, `/duel matches` et les commandes d’administration des arènes se consultent sur **duel**.

[Documentation officielle du transfert moderne](https://docs.papermc.io/velocity/player-information-forwarding/) · [Protection des serveurs Paper derrière Velocity](https://docs.papermc.io/velocity/security/)

## Fonctionnalités

| Fonction | Détail |
| --- | --- |
| Défis directs | Tape `/duel <joueur>`, règle les options dans le menu, puis envoie le défi. Le destinataire voit les règles et peut accepter ou refuser dans le chat. |
| File par kit | Deux joueurs qui attendent le même kit sont appariés pour une manche. En mode réseau, le serveur d’arènes vérifie la disponibilité après le transfert. |
| Livret Éditeur de kits | Clic droit en main principale pour ouvrir le menu et choisir un kit. Un admin distribue le livre. Le menu est aussi accessible par commande. |
| Disposition personnelle | Échange les cases dans le stockage, la barre rapide et la main secondaire. Choisis aussi la case active de départ. Le réglage est sauvegardé par joueur et par kit. |
| Équité des kits | Les deux joueurs reçoivent les mêmes objets, quantités et enchantements. Les pièces d’armure restent aux mêmes emplacements. L’éditeur utilise les cases du kit et conserve l’inventaire réel du joueur. |
| Aperçu et remise à zéro | Consulte le kit d’origine, ouvre son éditeur depuis l’aperçu, ou rétablis la disposition d’origine. Après une mise à jour d’un kit par un admin, ses dispositions repassent au modèle d’origine. |
| Gestion des kits | Crée et mets à jour un kit à partir de ton inventaire, ton armure et ta main secondaire. |
| Revanches | Après un résultat, le bouton dans le chat permet d’inviter le même adversaire avec le même kit et les mêmes règles pendant deux minutes. La revanche utilise une arène libre. |
| Invitations à la demande | Chaque joueur peut activer ou couper les défis directs. La file fonctionne séparément. |
| Statistiques persistantes | Victoires, défaites, nuls, série en cours et record personnel. |
| Classement | Top 10 par victoires, puis par plus petit nombre de défaites en cas d’égalité. |
| Historique | Les cinq derniers résultats personnels avec le kit et l’adversaire. |
| Duels en cours | Liste les joueurs, le kit, l’arène et la phase de préparation. |
| Déroulement du duel | De 1 à 255 manches exactes. Chaque manche a son compte à rebours et sa limite de temps. La sortie ou la déconnexion vaut forfait. Les stats comptent le résultat du match entier. Un forfait avant le premier combat est exclu des stats. |
| Arènes parallèles | Une partie par arène. Plusieurs parties tournent dans des volumes séparés. Un admin peut arrêter une partie sans modifier les stats. |
| Protection des duels | Limites en 3D, accès bloqué aux autres joueurs pendant le duel, restrictions sur les dégâts, interactions, commandes et transferts d’objets. Les combats se jouent en mode Aventure par défaut. Si la casse ou la pose est activée, le plugin passe les joueurs en Survie avec les protections de l’arène. |
| Retour et récupération | Le serveur restaure notamment la position, l’inventaire, l’armure, l’expérience, les effets et le mode de jeu. Après un arrêt brutal, la récupération s’effectue à la reconnexion. Si le monde de retour est indisponible, le joueur revient au spawn du monde principal. |

## Envoyer un défi

1. Tape `/duel <joueur>`.
2. Choisis une arène ou laisse **Automatique** pour utiliser une arène libre. Choisis ensuite le kit.
3. Choisis **de 1 à 255 manches**, dans les limites configurées. Clic gauche +1, clic droit −1. Maintiens **Maj** pour avancer ou reculer de dix. Une manche qui atteint sa limite de temps est nulle. Le score après la dernière manche détermine le vainqueur ou le match nul.
4. Règle la durée d’une manche. Le clic gauche avance d’une valeur, le clic droit recule. Le compte à rebours de départ utilise le réglage serveur.
5. Clique sur la teinture verte. L’adversaire reçoit le récapitulatif dans le chat.

Entre les manches, le kit est remis à neuf et les deux joueurs retournent à leur départ. Après une élimination, clique sur **Réapparaître** pour continuer. Tu as 30 secondes si une autre manche doit se jouer. La file automatique utilise les réglages serveur et une seule manche.

## Disposition personnelle

1. Tape `/duelkit editor classic` ou ouvre le livre **Éditeur de kits** avec un clic droit.
2. Clique sur une case, puis sur une autre pour les échanger. Tu peux aussi sélectionner une case vide. Dans le menu, les trois premières lignes représentent le stockage et la quatrième représente la barre rapide. L’emplacement 41 du menu correspond à la main secondaire, après les quatre pièces d’armure.
3. Fais un clic droit sur une case de la barre rapide pour la sélectionner au début des prochains duels.
4. Clique sur la teinture verte **Enregistrer ma disposition**. La barrière charge la disposition d’origine dans l’éditeur. Clique ensuite sur la teinture verte pour appliquer cette remise à zéro.

## Commandes joueur

| Commande | Effet |
| --- | --- |
| `/duel help` | Ouvre l’aide des duels |
| `/duel <joueur>` | Ouvre les paramètres du défi. La syntaxe précédente `/duel <joueur> [kit] [arène]` préremplit les choix dans le même menu |
| `/duel accept [joueur]` | Accepte l’invitation |
| `/duel deny [joueur]` | Refuse l’invitation |
| `/duel leave` | Déclare forfait en duel ou annule les invitations et la file |
| `/ff` | Déclare forfait dans le match en cours |
| `/duel queue join [kit]` | Entre dans la file du kit. Sans argument, utilise le kit par défaut |
| `/duel queue status` | Affiche ta file et le nombre de joueurs qui attendent ce kit. `/duel queue` donne aussi le statut |
| `/duel queue leave` | Quitte la file |
| `/duel rematch` | Propose une revanche à ton dernier adversaire disponible |
| `/duel invites [on\|off]` | Affiche ou change ton réglage d’invitations |
| `/duel matches` | Affiche les duels en cours |
| `/duel stats [joueur]` | Affiche tes statistiques ou celles d’un joueur connecté |
| `/duel top` | Affiche le classement des dix premiers |
| `/duel history` | Affiche tes cinq derniers résultats |
| `/duelkit help` | Ouvre l’aide des kits |
| `/duelkit list` | Liste les kits disponibles |
| `/duelkit preview <kit>` | Ouvre l’aperçu du kit d’origine |
| `/duelkit editor [kit]` | Ouvre le menu de tes kits ou l’éditeur du kit indiqué |
| `/duelkit reset <kit>` | Réinitialise ta disposition pour ce kit |

## Commandes admin

| Commande | Effet |
| --- | --- |
| `/duelkit save <kit>` | Crée un kit à partir de ton inventaire |
| `/duelkit update <kit>` | Remplace le kit par ton inventaire actuel |
| `/duelkit delete <kit>` | Supprime un kit. Pour supprimer le kit par défaut, change d’abord la configuration et redémarre |
| `/duelkit giveeditor [joueur]` | Donne le livre à un joueur connecté, ou à toi-même si tu omets le pseudo |
| `/duelarena help` | Ouvre l’aide des arènes |
| `/duelarena create <arène>` | Crée une arène et ouvre les réglages en jeu |
| `/duelarena settings <arène>` | Rouvre les réglages de l’arène |
| `/duelarena pos1 <arène>` | Enregistre le premier coin du volume à ta position |
| `/duelarena pos2 <arène>` | Enregistre le coin opposé du volume à ta position |
| `/duelarena spawn1 <arène>` | Enregistre le départ du premier joueur avec ton orientation |
| `/duelarena spawn2 <arène>` | Enregistre le départ du deuxième joueur avec ton orientation |
| `/duelarena list` | Liste les arènes et leur état |
| `/duelarena stop <arène>` | Annule le duel actif dans cette arène |
| `/duelarena delete <arène>` | Supprime une arène libre |

`pvpduels.play` est accordée par défaut. `pvpduels.admin` est accordée aux opérateurs et inclut `pvpduels.play`.

## Préparer une arène

Construis-la dans une zone dédiée. Active le PvP dans son monde. Utilise par exemple `/duelarena create forge`, puis `pos1`, `pos2`, `spawn1` et `spawn2` avec le nom `forge`. Les deux départs doivent être dans le volume et à au moins deux blocs l’un de l’autre. Laisse assez de hauteur pour les sauts et les charges de vent. Vérifie son état avec `/duelarena list`.

### Réglages par arène

Ouvre `/duelarena settings <arène>` sur le serveur **duel** ou sur le serveur Paper en mode local. Les quatre boutons du bas enregistrent les limites et les départs à ta position. Chaque modification est enregistrée immédiatement dans `arenas.yml`. Les modifications s’appliquent aux prochains matchs.

| Réglage | Par défaut |
| --- | --- |
| Arène ouverte | Oui |
| Kits autorisés | Tous. Clique sur un kit pour commencer une liste de kits précis, puis active les autres un par un. Le coffre rétablit tous les kits |
| Maximum de manches | 255. Clic gauche +1, clic droit −1, Maj ±10 |
| Casse de blocs | Non |
| Pose de blocs | Non |
| Perles de l’Ender | Oui |
| Potions buvables et lançables | Oui |
| Régénération naturelle | Oui |
| Perte de faim | Oui |
| Dégâts de chute | Oui |
| Dégâts de feu et de lave | Oui |

La casse et la pose concernent les blocs simples à l’intérieur de l’arène, à une case du bord. Cela couvre notamment la pierre, la cobblestone, la terre, les planches, la laine, le béton, la terracotta et le verre. Les blocs cassés ne donnent aucun objet ni XP. Le plugin restaure le terrain entre les manches et à la fin du match. Un journal local conserve les états originaux pour la restauration au redémarrage. La limite est de 2 048 positions modifiées par match. Si un monde est indisponible lors de la récupération, l’arène reste fermée aux matchs jusqu’à restauration.

## Configuration

Modifie `plugins/PvPDuels/config.yml` puis redémarre.

| Clé | Valeur par défaut |
| --- | --- |
| `default-kit` | `classic` |
| `invitation-seconds` | 45 secondes |
| `countdown-seconds` | 5 secondes |
| `match-seconds` | 300 secondes par manche par défaut |
| `max-rounds` | 255. Limite du menu de défi sur le lobby ou en mode local |
| `queue-enabled` | `true`. Ajoute la clé avec la valeur `false` pour couper la file sur une installation existante |

Les dispositions, les invitations et les résultats sont sauvegardés dans `plugins/PvPDuels/profiles.yml`.

## Compiler

Avec Java 21 et Maven, lance `mvn clean package` pour Paper et `mvn -f velocity/pom.xml clean package` pour Velocity. Les JAR sont générés dans `target/` et `velocity/target/`.








Test