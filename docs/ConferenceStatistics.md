# Statistiques par conférence

## Statistiques affichées

Le catalogue des conférences affiche les soumissions, les acceptations, les talks en attente et les refus. Il permet de trier les conférences par nombre de soumissions ou d’acceptations et de filtrer par année.

La page « Statistiques » (`/conferences/statistics`) présente les cumuls par année de début et un total général. Les conférences sans année connue figurent sur une ligne séparée et sont incluses dans le total.

## Calcul des compteurs

Un talk compte une fois pour la conférence à laquelle il est rattaché par identifiant, quel que soit le nombre de speakers.

| Compteur | Statuts comptabilisés |
| --- | --- |
| Soumissions | `SUBMITTED`, `ACCEPTED`, `REJECTED`, `DONE` |
| Acceptations | `ACCEPTED`, `DONE` |
| En attente | `SUBMITTED` |
| Refus | `REJECTED` |

L’API stocke les quatre compteurs sur chaque conférence et les renvoie dans `GET /conferences`. La création, la modification ou la suppression d’un talk et la mise à jour des compteurs concernés se font dans la même transaction Firestore. Le front calcule les cumuls annuels à partir du catalogue partagé avec la liste.

## Première mise en service des quatre compteurs

Si l’environnement comporte déjà des données, suspendre les écritures sur les talks et les conférences avant de lancer le déploiement habituel. Inclure les accès directs aux révisions Cloud Run, les tâches planifiées et les imports, puis attendre la fin des écritures en cours.

Au démarrage, l’API recalcule les compteurs manquants ou incohérents à partir des talks. Cloud Run attend que l’API soit prête avant d’envoyer le trafic à la nouvelle révision. Rétablir les écritures après le succès du déploiement. En cas d’échec ou de retour à la révision précédente pendant cette bascule, garder les écritures suspendues jusqu’au prochain déploiement réussi.
