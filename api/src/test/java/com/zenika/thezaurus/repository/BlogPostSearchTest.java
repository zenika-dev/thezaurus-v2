package com.zenika.thezaurus.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BlogPostSearchTest {
    @Test
    void searchesAuthorsAndTagsAcrossAllPagesAndCombinesOffice() throws Exception {
        var repository = new BlogPostRepository();
        repository.firestore = mock(Firestore.class);
        repository.mapper = new ObjectMapper();
        repository.collectionPrefix = Optional.empty();
        var collection = mock(CollectionReference.class);
        var snapshot = mock(QuerySnapshot.class);
        when(repository.firestore.collection("blog_posts")).thenReturn(collection);
        when(collection.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        List<QueryDocumentSnapshot> documents = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            var document = mock(QueryDocumentSnapshot.class);
            when(document.getId()).thenReturn("post-" + i);
            when(document.getData())
                    .thenReturn(Map.of(
                            "title",
                            "Article " + i,
                            "office",
                            "paris",
                            "writers",
                            List.of(
                                    i == 0
                                            ? Map.of("name", "Élodie")
                                            : Map.of("name", "Élodie", "email", "elodie@zenika.com")),
                            "tags",
                            List.of(i == 24 ? "sécurité" : "java")));
            documents.add(document);
        }
        when(snapshot.getDocuments()).thenReturn(documents);

        assertEquals(0, repository.findPaged(0, 10, null, null, "null", null).total());
        var result = repository.findPaged(0, 10, null, "elodie@zenika.com", "elodie securite", " PARIS ");
        assertEquals(1, result.total());
        assertEquals("post-24", result.items().getFirst().getId());
        assertEquals(
                0, repository.findPaged(0, 10, null, null, "securite", "nantes").total());
    }
}
