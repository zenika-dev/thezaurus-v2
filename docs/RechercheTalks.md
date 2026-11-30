# Recherche des talks avec Lucene

## Pourquoi Apache Lucene ?

Apache Lucene est une bibliothèque Java open source qui permet de construire un index et d’y effectuer des recherches textuelles ou structurées. TheZaurus l’utilise pour accélérer la recherche par fragments de mots et les filtres combinés dans `GET /talks`. L’index réduit le nombre de talks à vérifier en Java. Lucene tourne dans l’API, sans service de recherche supplémentaire, et Firestore reste la source de vérité. [Documentation officielle d’Apache Lucene](https://lucene.apache.org/core/)

## Contrat de recherche

Le paramètre `q` recherche dans le titre, la description, les noms et e-mails des intervenants et le nom de la conférence. Chaque fragment séparé par des espaces doit apparaître dans au moins un de ces champs. La recherche accepte les fragments de mots et ignore la casse et les accents.

Pour une conférence liée, la recherche utilise le nom du document Firestore même si un autre champ de la conférence est illisible. Si ce nom manque ou est illisible, elle reprend le nom embarqué dans le talk.
Elle reprend aussi le nom embarqué si le nom lié est vide ou si la référence historique ne désigne pas un document de conférence.

On peut combiner `q` et `filters`. Cet exemple cherche le fragment « kuber » parmi les talks de l’agence de Paris.

Une requête avec `filters` dispose d’un budget de 3 900 caractères pour les paramètres encodés `q` et `filters`, noms et séparateurs compris.

```powershell
curl.exe --get "$apiBaseUrl/talks" --data-urlencode 'q=kuber' --data-urlencode 'filters=[{"field":"office","operator":"oneOf","values":["paris"]}]'
```

`$apiBaseUrl` désigne l’URL de base de l’API. Les options disponibles sont exposées par `GET /talks/filter-options`. Les liens depuis les compteurs de conférence utilisent le même paramètre `filters` pour ouvrir la liste des talks préfiltrée. [Contrat OpenAPI](../api/openapi.json)

Les options sont construites à partir des talks que la liste sait lire. Si deux chargements successifs des options sont invalidés par des modifications de talks ou la suppression d’une conférence, l’API répond `503` pour éviter de poursuivre les scans dans la même requête.

Pour le filtre `conference`, `name:` désigne un nom de conférence saisi librement et `id:` désigne explicitement un identifiant. Par exemple, `id:name:Devoxx` désigne l’identifiant `name:Devoxx`. Les identifiants ordinaires peuvent aussi être transmis sans préfixe.

## Fonctionnement dans TheZaurus

Lucene est embarqué dans la JVM et s’active avec `TALK_SEARCH_INDEX_ENABLED=true`. Par défaut, `GET /talks` utilise Firestore. Une fois Lucene activé, l’API construit une projection en mémoire au démarrage et observe les deux collections. La synchronisation relit par lot les talks modifiés et les conférences nécessaires. Quand seule une conférence change, elle réutilise les talks associés déjà présents dans la projection. Lorsqu’un talk change de conférence, le synchroniseur réhydrate aussi les autres talks rattachés à l’ancienne et à la nouvelle conférence. Tous utilisent la même lecture des compteurs, même si les notifications des conférences arrivent plus tard. La lecture complète sert au démarrage et à la réconciliation après un échec de synchronisation. Les requêtes utilisent une projection et un lecteur Lucene de la même révision.

Lucene peut servir directement une page et son total exact si l’index suffit, comme pour la liste simple et les filtres combinés du banc. Pour la recherche textuelle et les critères qui demandent une vérification métier, Lucene présélectionne les candidats, puis le code Java applique les mêmes règles que le parcours Firestore. Cette vérification parcourt les candidats par lots avec `searchAfter`. Quand aucune clause Lucene ni recherche textuelle ne permet de réduire les candidats, le prédicat peut s’appliquer directement à la projection. Le tri, les valeurs absentes, le total exact et la pagination font partie du contrat de l’API.

Les deux parcours reçoivent un `TalkSearchQuery` et réutilisent son prédicat métier. Une recherche Lucene admise conserve la projection et le lecteur cohérents jusqu’à la fin de la réponse, même si une notification arrive entre-temps. Les demandes suivantes vérifient la révision avant d’utiliser l’index. Les changements des seuls compteurs de conférence actualisent les données renvoyées sans invalider l’index. Les recherches déjà possibles continuent avec la dernière projection publiée. Un renommage ou une nouvelle modification d’un talk peut rendre l’index indisponible jusqu’à la publication suivante.

Pendant la transition des compteurs, Lucene conserve les conférences V1 dans la projection sans recalculer leurs compteurs. Une page qui contient un talk lié à une conférence V1 est servie par Firestore. Ce parcours recalcule les compteurs de chaque conférence V1 de la page à partir de ses talks, y compris lorsqu’un writer V1 a modifié un talk seul.

L’index est reconstruit au redémarrage. Quand une projection existe, les recherches attendent la fin d’une publication en cours avant de vérifier sa fraîcheur. Les options de filtres sont calculées à la demande depuis la projection prête, puis réutilisées pour cette version de la projection. L’API utilise Firestore si la projection est indisponible, si sa révision est dépassée, si une recherche Lucene échoue ou si une écoute Firestore échoue. Le synchroniseur écarte les lectures déjà dépassées avant d’appliquer leurs changements. Des écritures continues peuvent prolonger le recours à Firestore. Les clés de tri Lucene trop longues, pour un titre ou une date, déclenchent un tri Java exact avant pagination. Les segments et la projection occupent la mémoire du processus Java. L’activation sur Cloud Run reste à valider pour les périodes sans CPU et les écarts de fraîcheur entre instances.

## Vérification locale

Avec Firestore Emulator sur le port 9000, depuis `api` et avec Java 21, jouer les cas HTTP sur une collection isolée.

```powershell
./mvnw.cmd "-Dtest=TalkSearchIntegrationTest#compareWithGetTalks" "-Dtalk-search.integration=true" test
```

## Mesures d’implémentation à 15 000 talks

Ces mesures ont été réalisées pendant l’implémentation avec Firestore Emulator (`local-dev`, base `(default)`), sur un corpus de 15 000 talks dans `dev_talks`, 500 utilisateurs et 30 conférences.

Les temps mesurent la recherche et la récupération d’une page de 20 talks, conférences comprises, après cinq échauffements. Chaque scénario compare dix mesures par parcours et vérifie la parité des réponses. Le p95 correspond à la plus lente des dix mesures.

La liste simple et les filtres combinés seuls utilisent la pagination directe sur l’index. Les recherches textuelles vérifient les candidats par lots.

| Requête | Total exact | Firestore p50 / p95 (ms) | Lucene p50 / p95 (ms) |
| --- | ---: | ---: | ---: |
| Liste simple | 15000 | 1437,6 / 2031,6 | 12,3 / 24,3 |
| Filtres combinés | 476 | 849,7 / 962,6 | 13,4 / 18,0 |
| Fragment global seul | 1623 | 1421,4 / 1601,7 | 91,7 / 115,6 |
| Fragment global avec filtres combinés | 55 | 1496,8 / 2519,6 | 13,2 / 16,6 |
| Titre contient | 574 | 1890,2 / 2477,9 | 57,8 / 62,2 |
| Titre contient avec filtres combinés | 19 | 1900,4 / 3614,3 | 8,4 / 32,8 |
| Description contient | 1089 | 2105,7 / 3113,5 | 98,8 / 149,0 |
| Notes contient | 298 | 1225,2 / 1250,6 | 32,6 / 36,7 |
| Supports contient | 10 | 1047,0 / 1298,9 | 1,5 / 2,1 |
| Replay contient | 8 | 1131,0 / 1198,4 | 1,7 / 2,8 |

Les trois filtres sans présélection Lucene ont été comparés avant et après le passage au parcours direct sur la projection mémoire. La variante « avant » parcourait les candidats de l’index par lots. Les cas intervenant et personnel utilisent un email absent du corpus. Firestore et le parcours optimisé ont renvoyé les mêmes réponses et les mêmes totaux.

| Requête | Total exact | Firestore p50 / p95 (ms) | Lecture Lucene avant optimisation p50 / p95 (ms) | Projection mémoire p50 / p95 (ms) |
| --- | ---: | ---: | ---: | ---: |
| Conférence renseignée | 15000 | 978,6 / 1126,9 | 1633,7 / 1814,0 | 19,5 / 50,8 |
| Intervenant absent | 0 | 951,8 / 1120,3 | 1630,1 / 1765,3 | 10,5 / 15,1 |
| Filtre personnel sans résultat | 0 | 949,1 / 984,9 | 1673,9 / 2099,5 | 7,6 / 11,0 |

La construction de l’index a pris 6,8 s après lecture Firestore lors du second passage. Les segments occupaient 11,1 Mo dans le répertoire en mémoire, hors projection et allocations Java. Ces mesures à chaud ont été réalisées sur une instance locale sans flux continu d’écritures.

## Mesures pendant les écritures

Ce banc local utilisait 15 001 talks, dont un talk temporaire, et lançait 20 recherches sans filtre pendant une rafale de 30 écritures. Le scénario mixte alternait une modification du titre du talk et une modification des compteurs de sa conférence. Le décompte des documents lus additionne les totaux exacts des requêtes passées sur Firestore, qui parcouraient la collection entière.

| Écritures | Recherches en repli | Documents de talks lus par les replis |
| --- | ---: | ---: |
| Compteurs seuls avant séparation de l’actualisation | 19 / 20 | 285 019 |
| Compteurs seuls après séparation | 0 / 20 | 0 |
| Titres et compteurs après séparation | 8 / 20 | 120 008 |

La variante « avant » invalidait encore la recherche à chaque changement de compteur malgré la suppression du recalcul des fragments. Les variantes « avant » de ces deux comparaisons étaient des états intermédiaires du répertoire de travail, sans révision Git dédiée. Les écritures de compteur actualisent encore les conférences dans la projection. Les nombres excluent les lectures de synchronisation et ne mesurent pas la facturation Firestore. Le scénario mixte montre que les modifications de champs indexés peuvent encore déclencher des replis.
