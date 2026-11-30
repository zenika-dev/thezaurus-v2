# Sujet UI 3 — Recherche et filtres

Terminé le 4 novembre 2026, strictement local, sur la branche codex/ui-3-recherche-filtres. Départ vérifié au commit origin/main 0c1f14fefd31d00c526195df51e34dab51f3c2a5, checkout initial propre. Aucun AGENTS.md applicable au départ ; les règles Next générées pendant le lancement ont ensuite été lues avec la documentation des hooks concernés.

## Retouche demandée : en-tête compact

Les filtres secondaires, recherche comprise, sont repliés par défaut. Le bouton « Filtres », le compteur et, selon la liste, « Mes talks » ou « Mes articles » restent visibles. Les conférences utilisent le même panneau repliable. Le nombre de critères secondaires actifs apparaît sur le bouton, même panneau fermé. Replier le panneau conserve les critères et le texte saisi ; ouverture possible au clavier, aria-expanded et aria-controls renseignés.

Les anciennes captures after-*.png ci-dessous sont l’état avant cette retouche. Les nouvelles captures compact-*.png utilisent exactement les mêmes données synthétiques, l’auth locale UI8, le thème clair et les dimensions 1440 × 1000 / 390 × 844.

| Écran | État final replié | Panneau ouvert | Recherche active, panneau replié |
| --- | --- | --- | --- |
| Talks | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-expanded-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-expanded-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-active-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-talks-active-mobile.png) |
| Articles | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-expanded-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-expanded-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-active-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-articles-active-mobile.png) |
| Conférences | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-expanded-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-expanded-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-active-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/compact-conferences-active-mobile.png) |

Vérifié dans le navigateur sur les trois écrans : panneau caché à l’arrivée, ouverture par Entrée, recherche donnant un résultat, fermeture conservant ce résultat et indicateur « Filtres (1) », réouverture conservant la saisie. Largeur document égale à la fenêtre pour les deux dimensions, panneau ouvert et fermé. Images inspectées.

19 tests frontend concernés passent (recherche, panneau, filtres personnels et pagination ; test de pagination relancé après adaptation de l’attente du chargement). TypeScript, ESLint et git diff --check passent. Aucun changement API dans cette retouche.

Fichiers de cette retouche : front/shared/ui/FilterPanel.tsx (nouveau), ContributionFilters.tsx, ConferencesList.tsx ; tests search-filters.test.tsx, personal-filters.test.tsx et pagination.test.tsx.

Nettoyage : frontend dédié sur 3103 et API dédiée 8083 arrêtés après vérification ; onglet de test fermé. Services communs préservés.

## Constat vérifié et corrections

Les trois listes d’origine ne proposaient aucune recherche textuelle. Les talks et articles avaient des filtres statut/personnel et une pagination API ; les conférences avaient année et CFP ouvert/fermé. Le constat est confirmé dans le code et dans les captures de référence authentifiées.

- Talks : recherche titre, nom/e-mail des speakers et nom de conférence.
- Articles : recherche titre, nom/e-mail des auteurs et tags.
- Contributions : filtre agence, compteur du total filtré, remise à zéro complète, critères conservés dans l’URL et lors des changements de page. Les changements rapides de critères se composent avant la navigation suivante.
- Conférences : recherche nom/ville/pays/adresse, filtre type, état « Sans CFP », compteur, remise à zéro et message vide adapté. Les filtres année et CFP restent combinables.
- Recherche littérale, insensible à la casse et aux accents, tous les mots recherchés devant apparaître dans les champs. Validation par bouton ou Entrée.

## Pagination et API

GET /talks et /blog-posts acceptent désormais q et office. Le filtrage est fait sur tous les enregistrements correspondants AVANT le calcul du total et la pagination. Les noms des conférences associées aux talks sont résolus avant la recherche. Le contrat OpenAPI et ses types ont été régénérés. Les conférences sont déjà renvoyées intégralement : leur recherche cliente porte donc sur toute la liste.

Le parcours Firestore côté repository reste actif par défaut. La recherche par nom de conférence lit les noms par lot. L’intégration ultérieure de Lucene est facultative et documentée dans [Recherche des talks](../../docs/RechercheTalks.md).

## Captures comparables

Mode local UI8 c6c456f6924aaa52ff31a7aae6e44ba8d8288700 repris en commit local 0a6ed91. Vraie session NextAuth de développement, identité dev@zenika.com, aucun Google. Même frontend du worktree sur localhost:3103, thème clair, desktop 1440 × 1000 et mobile 390 × 844. Les quatre composants UI d’origine ont été temporairement restaurés depuis origin/main pour les captures « Avant », puis les modifications ont été remises ; aucune capture d’un autre worktree n’est utilisée comme preuve du changement.

Même jeu synthétique avant/après : 12 talks, 12 articles et 3 conférences. Notre API modifiée était sur localhost:8083, collections dédiées ui3_search_audit, émulateurs Firestore/GCS/Mailpit communs. Une API de ce sujet est nécessaire pour vérifier les nouveaux paramètres q/office ; l’API mock UI8 8088 ne contient pas ces modifications. Aucune donnée de production. Les captures « Après » sans recherche correspondent aux mêmes critères que « Avant » ; les captures « Recherche » illustrent ensuite les nouveaux filtres.

| Écran | Desktop | Mobile | Recherche filtrée |
| --- | --- | --- | --- |
| Talks | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-talks-desktop.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-talks-desktop.png) | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-talks-mobile.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-talks-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-talks-search-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-talks-search-mobile.png) |
| Articles | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-articles-desktop.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-articles-desktop.png) | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-articles-mobile.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-articles-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-articles-search-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-articles-search-mobile.png) |
| Conférences | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-conferences-desktop.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-conferences-desktop.png) | [Avant](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/before-conferences-mobile.png) · [Après](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-conferences-mobile.png) | [Desktop](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-conferences-search-desktop.png) · [Mobile](C:/Users/MaximeMAINGUET/.codex/worktrees/f8f9/thezaurus-v2/artifacts/ui-3/after-conferences-search-mobile.png) |

Deux captures supplémentaires reference-auth-desktop.png et reference-auth-mobile.png documentent la barrière de connexion observée initialement ; elles ne servent pas de validation des listes.

## Vérifications

- 53 tests Java ciblés passent sous Linux Docker : repositories, recherche texte, services et endpoints HTTP. Formatage Spotless, compilation et packaging passent. Les tests HTTP Windows échouaient avant démarrage sur les sockets locaux ; leur exécution Docker a levé cette limitation.
- 27 tests frontend ciblés passent : recherche/transport des paramètres, composition rapide, pagination, filtres personnels, session et auth locale. TypeScript et ESLint passent.
- Navigateur : élément absent de la première page retrouvé par la recherche ; compteur 12 → 1 ; combinaison recherche/agence/statut/personnel ; zéro résultat puis réinitialisation 0 → 12 ; conférence trouvée avec « montreal » puis type + sans CFP ; réinitialisation 1 → 3.
- Largeur document égale à la largeur de fenêtre (1440 et 390) sur les trois écrans. Le tableau de talks garde son défilement horizontal interne.
- Images inspectées. Les erreurs console observées pendant les parcours sont les 404 attendues des photos absentes des personnes synthétiques, avec avatars de repli.
- git diff --check passe.

## Point existant hors périmètre

L’API d’origine écrit l’enum Office des articles en majuscules dans Firestore, alors que Office.fromValue attend la valeur JSON minuscule. Une création locale a reproduit « Agence inconnue : PARIS » lors de la relecture. Aucun code de ce sujet n’a corrigé ce défaut ; seules les fixtures ui3-post-* de nos collections réservées ont été normalisées en minuscules dans l’émulateur. La procédure est explicite dans seed-local.mjs. Sujet 2 non modifié.

## Fichiers du sujet

- api/openapi.json
- api/src/main/java/com/zenika/thezaurus/repository/BlogPostRepository.java
- api/src/main/java/com/zenika/thezaurus/repository/TalkRepository.java
- api/src/main/java/com/zenika/thezaurus/resource/BlogPostResource.java
- api/src/main/java/com/zenika/thezaurus/resource/TalkResource.java
- api/src/main/java/com/zenika/thezaurus/service/BlogPostService.java
- api/src/main/java/com/zenika/thezaurus/service/TalkService.java
- api/src/test/java/com/zenika/thezaurus/repository/TalkRepositoryTest.java
- api/src/test/java/com/zenika/thezaurus/resource/BlogPostResourceTest.java
- api/src/test/java/com/zenika/thezaurus/resource/TalkResourceTest.java
- api/src/test/java/com/zenika/thezaurus/service/BlogPostServiceTest.java
- api/src/test/java/com/zenika/thezaurus/service/TalkServiceTest.java
- front/entities/post/api.ts
- front/entities/talk/api.ts
- front/features/blog-posts/ui/BlogPostsList.tsx
- front/features/conferences/ui/ConferencesList.tsx
- front/features/talks/ui/TalkTable.tsx
- front/shared/api/pagination.ts
- front/shared/api/schema.d.ts
- front/shared/lib/pagination-params.ts
- front/shared/lib/usePaginationUrlParams.ts
- front/shared/ui/ContributionFilters.tsx
- api/src/main/java/com/zenika/thezaurus/util/TextSearch.java
- api/src/test/java/com/zenika/thezaurus/repository/BlogPostSearchTest.java
- api/src/test/java/com/zenika/thezaurus/util/TextSearchTest.java
- front/shared/ui/SearchField.tsx
- front/tests/search-filters.test.tsx

Les artefacts comprennent ce compte rendu, les captures, seed-local.mjs et Dockerfile.api-tests. Les fichiers du commit commun d’authentification sont documentés séparément dans docs/LocalAuth.md. Le .env et front/.env.local sont ignorés par Git, aucun secret n’est inclus.

Chevauchements à prévoir à l’intégration : TalkTable, BlogPostsList et ConferencesList sont aussi travaillés par d’autres sujets (notamment UI8). Les modifications présentes ici concernent les outils de recherche/filtrage ; conserver les changements d’interactions des autres sujets lors de la combinaison. Les corrections de ce sujet restent non committées pour revue locale. Aucun push, PR, publication ou déploiement.

## Nettoyage vérifié

Frontend hôte du sujet 3 arrêté (PID serveur 10144 et CLI parent identifié), conteneurs thezaurus-ui3-front et thezaurus-ui3-api à l’état exited. Aucune écoute sur 3103 ni 8083. L’API partagée thezaurus-ui8-api reste active sur 8088 ; les services communs n’ont pas été arrêtés. L’onglet navigateur de test a été fermé et l’outil confirme « No open tabs ». Aucune fenêtre personnelle de Maxime n’a été fermée.
