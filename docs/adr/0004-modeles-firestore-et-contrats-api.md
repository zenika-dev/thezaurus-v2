# Distinguer les modèles Firestore des modèles de réponse de l’API

Un modèle Firestore représente les données durables d’une entité. Un modèle de réponse de l’API définit les données que le frontend reçoit pour un usage donné. Il peut inclure des valeurs calculées à la lecture, qui dépendent par exemple de l’utilisateur connecté.

L’application peut réutiliser le modèle Firestore dans une réponse quand les deux formes coïncident. Quand la réponse a des besoins propres, on introduit un DTO et on le construit à partir du modèle Firestore. Le contrat exposé au frontend peut ainsi évoluer indépendamment de la structure stockée. En contrepartie, il faut maintenir le mapping entre les deux objets.

Les modèles de réponse dédiés vont dans `com.zenika.thezaurus.resource.response`. Les modèles métier partagés, y compris ceux que Firestore persiste directement, restent dans `com.zenika.thezaurus.model`.

Par exemple, `Talk` est un modèle métier persisté dans Firestore. `TalkResponse` reprend ses champs et ajoute `canEdit`, calculé par l’API pour l’utilisateur courant. Le frontend utilise ce champ pour afficher le crayon.
