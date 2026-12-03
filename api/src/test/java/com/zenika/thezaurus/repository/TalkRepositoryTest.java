package com.zenika.thezaurus.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.api.core.ApiFutures;
import com.google.api.core.SettableApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldMask;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.firestore.WriteBatch;
import com.google.cloud.firestore.WriteResult;
import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkFilterQuery;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TalkStatus;
import jakarta.ws.rs.WebApplicationException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

public class TalkRepositoryTest {

    @Test
    void talkMoveRefreshesBothConferenceProjectionsBeforeTheirEventsArrive() throws Exception {
        var before = new Conference("before", "Avant", null);
        var after = new Conference("after", "Après", null);
        var original = new Talk("moved", "Talk déplacé", "Description").withConference(before);
        var moved = original.withConference(after);
        var oldPeer = new Talk("old-peer", "Talk avant", "Description").withConference(before);
        var newPeer = new Talk("new-peer", "Talk après", "Description").withConference(after);
        var previous = Map.of(
                original.id(), new TalkRepository.SearchDocument(original.id(), original, original),
                oldPeer.id(), new TalkRepository.SearchDocument(oldPeer.id(), oldPeer, oldPeer),
                newPeer.id(), new TalkRepository.SearchDocument(newPeer.id(), newPeer, newPeer));

        var conferenceCollection = Mockito.mock(CollectionReference.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferenceCollection);
        Mockito.when(collection.document(moved.id())).thenReturn(Mockito.mock(DocumentReference.class));
        Mockito.when(conferenceCollection.document(Mockito.anyString()))
                .thenReturn(Mockito.mock(DocumentReference.class));
        var movedDocument = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(movedDocument.exists()).thenReturn(true);
        Mockito.when(movedDocument.getId()).thenReturn(moved.id());
        Mockito.when(movedDocument.toObject(Talk.class)).thenReturn(moved);
        var oldConference = new Conference(before.id(), before.name(), null).withIdAndCounters(before.id(), 0, 1, 0, 0);
        var newConference = new Conference(after.id(), after.name(), null).withIdAndCounters(after.id(), 0, 2, 0, 0);
        var oldDocument = searchConferenceDocument(oldConference);
        var newDocument = searchConferenceDocument(newConference);
        Mockito.when(repository.firestore.getAll(Mockito.any(DocumentReference[].class)))
                .thenReturn(ApiFutures.immediateFuture(List.of(movedDocument)))
                .thenReturn(ApiFutures.immediateFuture(List.of(oldDocument, newDocument)));

        var refreshed = repository.searchDocuments(Set.of(moved.id()), Set.of(), previous);
        var counters = refreshed.stream()
                .collect(java.util.stream.Collectors.toMap(
                        TalkRepository.SearchDocument::id,
                        document -> document.resolved().conference().acceptedTalksAmount()));
        assertEquals(Map.of(moved.id(), 2, oldPeer.id(), 1, newPeer.id(), 2), counters);
    }

    private DocumentSnapshot searchConferenceDocument(Conference conference) {
        var document = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(document.exists()).thenReturn(true);
        Mockito.when(document.getId()).thenReturn(conference.id());
        Mockito.when(document.toObject(Conference.class)).thenReturn(conference);
        return document;
    }

    @Test
    void boundsOptionsReloadsWhenEveryReadIsInvalidated() throws Exception {
        Mockito.when(collection.get()).thenAnswer(ignored -> {
            repository.invalidateFilterOptions();
            return ApiFutures.immediateFuture(snapshot);
        });

        var error =
                assertThrows(com.zenika.thezaurus.exception.ThezaurusException.class, repository::findFilterOptions);
        assertEquals(503, error.getStatus().getStatusCode());
        Mockito.verify(collection, Mockito.times(2)).get();
    }

    @Test
    void slowOptionsReadDoesNotBlockSearchOrInvalidationAndDiscardsObsoleteOptions() throws Exception {
        var optionsQuery = Mockito.mock(Query.class);
        var firstRead = SettableApiFuture.<QuerySnapshot>create();
        var started = new CountDownLatch(1);
        var obsoleteSnapshot = Mockito.mock(QuerySnapshot.class);
        var obsoleteDocument = Mockito.mock(QueryDocumentSnapshot.class);
        var obsoleteTalk = Mockito.mock(Talk.class);
        Mockito.when(obsoleteTalk.id()).thenReturn("old");
        Mockito.when(obsoleteTalk.format()).thenReturn("obsolete");
        Mockito.when(obsoleteDocument.toObject(Talk.class)).thenReturn(obsoleteTalk);
        Mockito.when(obsoleteSnapshot.getDocuments()).thenReturn(List.of(obsoleteDocument));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of());
        Mockito.when(collection.whereEqualTo("office", "paris")).thenReturn(optionsQuery);
        Mockito.when(optionsQuery.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        Mockito.when(collection.get())
                .thenAnswer(ignored -> {
                    started.countDown();
                    return firstRead;
                })
                .thenReturn(ApiFutures.immediateFuture(snapshot));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var loading = executor.submit(repository::findFilterOptions);
                assertTrue(started.await(5, TimeUnit.SECONDS));
                var concurrent = executor.submit(repository::findFilterOptions);
                var search = executor.submit(
                        () -> repository.findPaged(new TalkSearchQuery(0, 10, null, null, "", "paris")));
                assertEquals(0, search.get(2, TimeUnit.SECONDS).total());
                executor.submit(repository::invalidateFilterOptions).get(2, TimeUnit.SECONDS);
                firstRead.set(obsoleteSnapshot);
                assertEquals(List.of(), loading.get(5, TimeUnit.SECONDS).formats());
                assertEquals(List.of(), concurrent.get(5, TimeUnit.SECONDS).formats());
                assertEquals(List.of(), repository.findFilterOptions().formats());
                Mockito.verify(collection, Mockito.times(2)).get();
            } finally {
                firstRead.set(obsoleteSnapshot);
            }
        }
    }

    @Test
    void searchesAllRecordsBeforePaginationAndCombinesOfficeAndSpeaker() throws Exception {
        List<QueryDocumentSnapshot> documents = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            QueryDocumentSnapshot document = Mockito.mock(QueryDocumentSnapshot.class);
            Talk talk = new Talk(
                    "talk-" + i,
                    "Un retour d’expérience",
                    i == 24 ? "Sécurité Java" : "Autre sujet",
                    List.of(com.zenika.thezaurus.model.User.builder()
                            .name("Élodie Martin")
                            .email("elodie@zenika.com")
                            .build()),
                    "paris",
                    null,
                    i == 24 ? TalkStatus.DONE : TalkStatus.PLANNED,
                    null,
                    "quickie",
                    "2026-05-15",
                    null,
                    null,
                    null,
                    null,
                    i == 24 ? 0 : null);
            Mockito.when(document.toObject(Talk.class)).thenReturn(talk);
            documents.add(document);
        }
        Mockito.when(snapshot.getDocuments()).thenReturn(documents);
        // This fixture exercises the Java predicates even when Firestore returns extra candidates.
        Mockito.when(collection.whereEqualTo("office", "paris")).thenReturn(collection);
        Mockito.when(collection.whereEqualTo("office", "nantes")).thenReturn(collection);
        Mockito.when(collection.whereIn("status", List.of("ACCEPTED", "DONE"))).thenReturn(collection);

        var result =
                repository.findPaged(new TalkSearchQuery(0, 10, null, "elodie@zenika.com", "securite elodie", "paris"));
        assertEquals(1, result.total());
        assertEquals("talk-24", result.items().getFirst().id());
        var filters = List.of(
                new TalkFilter("status", "oneOf", List.of("ACCEPTED", "DONE")),
                new TalkFilter("date", "between", List.of("2026-05-01", "2026-05-15")),
                new TalkFilter("audience", "equals", List.of("0")),
                new TalkFilter("replay", "missing", List.of()));
        var filtered =
                repository.findPaged(new TalkSearchQuery(0, 10, null, null, null, null, new TalkFilterQuery(filters)));
        assertEquals(1, filtered.total());
        assertEquals("talk-24", filtered.items().getFirst().id());
        var speaker =
                new TalkFilterQuery(List.of(new TalkFilter("speakers", "oneOf", List.of("email:elodie@zenika.com"))));
        assertEquals(
                25,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, null, null, speaker))
                        .total());
        assertTrue(repository.findFilterOptions().speakers().stream()
                .anyMatch(option -> "elodie@zenika.com".equals(option.email())));
        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(
                                0,
                                10,
                                null,
                                null,
                                null,
                                null,
                                new TalkFilterQuery(List.of(new TalkFilter("date", "before", List.of("2026-05-15"))))))
                        .total());
        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, "securite", "nantes"))
                        .total());
        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, "other@zenika.com", "securite", "paris"))
                        .total());
    }

    @Test
    void delegatesConferenceOutcomeAndKeepsLegacyVisibilityInJava() throws Exception {
        var conferences = Mockito.mock(Query.class);
        var statuses = Mockito.mock(Query.class);
        Mockito.when(collection.whereIn("conference.id", List.of("devfest", "mixit")))
                .thenReturn(conferences);
        Mockito.when(conferences.whereIn("status", List.of("ACCEPTED", "DONE"))).thenReturn(statuses);
        Mockito.when(statuses.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of());
        var filters = new TalkFilterQuery(List.of(
                new TalkFilter("conference", "oneOf", List.of("devfest", "mixit")),
                new TalkFilter("conferenceStatus", "oneOf", List.of("ACCEPTED")),
                new TalkFilter("visibility", "oneOf", List.of("PRIVATE"))));

        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, null, null, filters))
                        .total());
        Mockito.verify(statuses).get();
        Mockito.verifyNoMoreInteractions(statuses);
    }

    @Test
    void delegatesAudienceWithBoundsThatIncludeLegacyFractionalNumbers() throws Exception {
        var lower = Mockito.mock(Query.class);
        var bounded = Mockito.mock(Query.class);
        Mockito.when(collection.whereGreaterThan("audience", -1)).thenReturn(lower);
        Mockito.when(lower.whereLessThan("audience", 1L)).thenReturn(bounded);
        Mockito.when(bounded.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of());
        var filters = new TalkFilterQuery(List.of(new TalkFilter("audience", "equals", List.of("0"))));

        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, null, null, filters))
                        .total());
        Mockito.verify(bounded).get();
        Mockito.verify(collection, Mockito.never()).get();
    }

    @Test
    void delegatesExactChoicesAndIntersectsOfficeCriteria() throws Exception {
        var office = Mockito.mock(Query.class);
        var language = Mockito.mock(Query.class);
        var format = Mockito.mock(Query.class);
        Mockito.when(collection.whereEqualTo("office", "paris")).thenReturn(office);
        Mockito.when(office.whereEqualTo("language", "fr")).thenReturn(language);
        Mockito.when(language.whereIn("format", List.of("Atelier ", "quickie"))).thenReturn(format);
        Mockito.when(format.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of());
        var filters = new TalkFilterQuery(List.of(
                new TalkFilter("office", "oneOf", List.of("paris", "nantes")),
                new TalkFilter("format", "oneOf", List.of("Atelier ", "quickie", "quickie")),
                new TalkFilter("language", "oneOf", List.of("fr"))));

        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, "Java", "paris", filters))
                        .total());
        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, null, "lyon", filters))
                        .total());
        Mockito.verify(format).get();
        Mockito.verify(collection, Mockito.never()).get();
    }

    @Test
    void leavesAnOverBudgetCombinationAndMissingLanguageToJava() throws Exception {
        var formats = java.util.stream.IntStream.range(0, 6)
                .mapToObj(i -> "format" + i)
                .toList();
        var offices = java.util.stream.IntStream.range(0, 6)
                .mapToObj(i -> "office" + i)
                .toList();
        var query = Mockito.mock(Query.class);
        Mockito.when(collection.whereIn("format", formats)).thenReturn(query);
        Mockito.when(query.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        var legacy = Mockito.mock(QueryDocumentSnapshot.class);
        var excluded = Mockito.mock(QueryDocumentSnapshot.class);
        var matchingTalk = Mockito.mock(Talk.class);
        var excludedTalk = Mockito.mock(Talk.class);
        Mockito.when(legacy.toObject(Talk.class)).thenReturn(matchingTalk);
        Mockito.when(excluded.toObject(Talk.class)).thenReturn(excludedTalk);
        Mockito.when(matchingTalk.id()).thenReturn("legacy");
        Mockito.when(matchingTalk.format()).thenReturn("format0");
        Mockito.when(matchingTalk.office()).thenReturn("office0");
        Mockito.when(excludedTalk.id()).thenReturn("excluded");
        Mockito.when(excludedTalk.format()).thenReturn("format0");
        Mockito.when(excludedTalk.office()).thenReturn("other-office");
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(legacy, excluded));
        var filters = new TalkFilterQuery(List.of(
                new TalkFilter("format", "oneOf", formats),
                new TalkFilter("office", "oneOf", offices),
                new TalkFilter("language", "missing", List.of())));

        var result = repository.findPaged(new TalkSearchQuery(0, 1, TalkStatus.PLANNED, null, null, null, filters));
        assertEquals(1, result.total());
        assertEquals("legacy", result.items().getFirst().id());
        Mockito.verify(query).get();
        Mockito.verifyNoMoreInteractions(query);
        Mockito.verify(collection, Mockito.never()).get();
    }

    @Test
    void batchesConferenceNamesAndDoesNotEnrichAnEmptyPage() throws Exception {
        var conferences = Mockito.mock(CollectionReference.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferences);
        List<QueryDocumentSnapshot> talks = new ArrayList<>();
        List<DocumentSnapshot> names = new ArrayList<>();
        for (String id : List.of("a", "b")) {
            var talkDocument = Mockito.mock(QueryDocumentSnapshot.class);
            Mockito.when(talkDocument.toObject(Talk.class))
                    .thenReturn(
                            new Talk(id, "Talk", "Résumé").withConference(new Conference(id, "Nom historique", null)));
            talks.add(talkDocument);
            var reference = Mockito.mock(DocumentReference.class);
            Mockito.when(conferences.document(id)).thenReturn(reference);
            var name = Mockito.mock(DocumentSnapshot.class);
            Mockito.when(name.exists()).thenReturn(true);
            Mockito.when(name.getId()).thenReturn(id);
            Mockito.when(name.getString("name")).thenReturn("Conférence " + id);
            names.add(name);
        }
        Mockito.when(snapshot.getDocuments()).thenReturn(talks);
        Mockito.when(repository.firestore.getAll(Mockito.any(DocumentReference[].class), Mockito.any(FieldMask.class)))
                .thenReturn(ApiFutures.immediateFuture(names));

        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, "inexistant", null))
                        .total());
        assertEquals(
                0,
                repository
                        .findPaged(new TalkSearchQuery(0, 10, null, null, "inexistant encore", null))
                        .total());
        Mockito.verify(repository.firestore, Mockito.times(2))
                .getAll(Mockito.argThat(references -> references.length == 2), Mockito.any(FieldMask.class));
        Mockito.verify(collection, Mockito.times(2)).get();
        repository.findFilterOptions();
        Mockito.verify(collection, Mockito.times(2)).get();
        for (String id : List.of("a", "b")) {
            Mockito.verify(conferences.document(id), Mockito.never()).get();
        }
    }

    @Test
    void matchesCurrentConferenceNameBeforePagination() throws Exception {
        var conferences = Mockito.mock(CollectionReference.class);
        var reference = Mockito.mock(DocumentReference.class);
        var current = new Conference("edition", "DevFest Nantes", null);
        var name = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferences);
        Mockito.when(conferences.document("edition")).thenReturn(reference);
        Mockito.when(name.exists()).thenReturn(true);
        Mockito.when(name.getId()).thenReturn("edition");
        Mockito.when(name.getString("name")).thenReturn(current.name());
        Mockito.when(name.toObject(Conference.class)).thenReturn(current);
        Mockito.when(reference.get()).thenReturn(ApiFutures.immediateFuture(name));
        Mockito.when(repository.firestore.getAll(Mockito.any(DocumentReference[].class), Mockito.any(FieldMask.class)))
                .thenReturn(ApiFutures.immediateFuture(List.of(name)));
        var first = Mockito.mock(QueryDocumentSnapshot.class);
        var second = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(first.toObject(Talk.class))
                .thenReturn(new Talk("first", "Java", "Résumé")
                        .withConference(new Conference("edition", "Ancien nom", null)));
        Mockito.when(second.toObject(Talk.class))
                .thenReturn(new Talk("second", "Java avancé", "Résumé")
                        .withConference(new Conference("edition", null, null)));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(first, second));

        var page = repository.findPaged(new TalkSearchQuery(0, 1, null, null, "java nantes", null));
        assertEquals(2, page.total());
        assertEquals(1, page.items().size());
        assertEquals("DevFest Nantes", page.items().getFirst().conference().name());
        Mockito.verify(repository.firestore)
                .getAll(Mockito.argThat(refs -> refs.length == 1), Mockito.any(FieldMask.class));
        Mockito.verify(reference).get();
    }

    @Test
    void markingReminderSentOnlyUpdatesTheMarker() throws Exception {
        DocumentReference document = Mockito.mock(DocumentReference.class);
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Mockito.when(document.update("feedbackReminderSent", true)).thenReturn(ApiFutures.immediateFuture(null));

        repository.markFeedbackReminderSent("talk-1");

        Mockito.verify(document).update("feedbackReminderSent", true);
        Mockito.verify(document, Mockito.never()).set(Mockito.any(Talk.class));
    }

    @Test
    void rejectsAnInvalidConferenceIdBeforeCreatingATalk() throws Exception {
        var document = Mockito.mock(DocumentReference.class);
        var transaction = Mockito.mock(Transaction.class);
        var requested =
                new Talk("talk-1", "Talk", "Description").withConference(new Conference("invalid/path", "Name", null));
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(invocation -> {
                    Transaction.Function<?> callback = invocation.getArgument(0);
                    return ApiFutures.immediateFuture(callback.updateCallback(transaction));
                });

        var failure = assertThrows(WebApplicationException.class, () -> repository.create(requested));

        assertEquals(400, failure.getResponse().getStatus());
        Mockito.verify(repository.firestore, Mockito.never()).collection("conferences");
    }

    @Test
    void creatingATalkIgnoresTheClientReminderMarker() throws Exception {
        DocumentReference document = Mockito.mock(DocumentReference.class);
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Transaction transaction = Mockito.mock(Transaction.class);
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(invocation -> {
                    Transaction.Function<?> callback = invocation.getArgument(0);
                    return ApiFutures.immediateFuture(callback.updateCallback(transaction));
                });
        Talk requested = new Talk(
                        "talk-1",
                        "Talk",
                        "Description",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true)
                .withFormat("quicky");

        Talk created = repository.create(requested);

        assertEquals(false, created.feedbackReminderSent());
        Mockito.verify(transaction).create(Mockito.eq(document), Mockito.any(java.util.Map.class));
    }

    @Test
    void creatingAnExistingTalkNeverOverwritesItsReminderMarker() {
        DocumentReference document = Mockito.mock(DocumentReference.class);
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Transaction transaction = Mockito.mock(Transaction.class);
        Mockito.when(transaction.create(Mockito.any(), Mockito.any()))
                .thenThrow(new IllegalStateException("Document already exists"));
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(invocation -> {
                    Transaction.Function<?> callback = invocation.getArgument(0);
                    return ApiFutures.immediateFuture(callback.updateCallback(transaction));
                });

        assertThrows(
                IllegalStateException.class,
                () -> repository.create(new Talk("talk-1", "Talk", "Description").withFormat("quicky")));

        Mockito.verify(document, Mockito.never()).set(Mockito.any(Talk.class));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = {true, false})
    void editingATalkPreservesTheStoredReminderMarker(Boolean stored) throws Exception {
        DocumentReference document = Mockito.mock(DocumentReference.class);
        DocumentSnapshot current = Mockito.mock(DocumentSnapshot.class);
        Transaction transaction = Mockito.mock(Transaction.class);
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Mockito.when(current.exists()).thenReturn(true);
        Mockito.when(current.getBoolean("feedbackReminderSent")).thenReturn(stored);
        Mockito.when(current.toObject(Talk.class)).thenReturn(new Talk("talk-1", "Old talk", "Description"));
        Mockito.when(transaction.get(document)).thenReturn(ApiFutures.immediateFuture(current));
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(invocation -> {
                    Transaction.Function<?> callback = invocation.getArgument(0);
                    return ApiFutures.immediateFuture(callback.updateCallback(transaction));
                });
        Talk requested = new Talk("ignored-id", "Edited talk", "Description")
                .withFeedbackReminderSent(!Boolean.TRUE.equals(stored));

        Talk updated = repository.update("talk-1", requested, talk -> true);

        assertEquals(Boolean.TRUE.equals(stored), updated.feedbackReminderSent());
        assertEquals("talk-1", updated.id());
        assertEquals("Edited talk", updated.title());
        var ordered = Mockito.inOrder(transaction);
        ordered.verify(transaction).get(document);
        ordered.verify(transaction).set(Mockito.eq(document), Mockito.any(java.util.Map.class));
        Mockito.verify(document, Mockito.never()).set(Mockito.any(Talk.class));
    }

    @Test
    void preservingAnArchivedFormatStillAllowsEditingTheTalk() throws Exception {
        var document = Mockito.mock(DocumentReference.class);
        var stored = Mockito.mock(DocumentSnapshot.class);
        var transaction = Mockito.mock(Transaction.class);
        var talk = new Talk("talk-1", "Titre", "Résumé").withFormat("format-archive");
        Mockito.when(collection.document("talk-1")).thenReturn(document);
        Mockito.when(stored.exists()).thenReturn(true);
        Mockito.when(stored.getString("format")).thenReturn("format-archive");
        Mockito.when(stored.toObject(Talk.class)).thenReturn(talk);
        Mockito.when(transaction.get(document)).thenReturn(ApiFutures.immediateFuture(stored));
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(invocation -> ApiFutures.immediateFuture(
                        ((Transaction.Function<?>) invocation.getArgument(0)).updateCallback(transaction)));

        assertEquals(
                "format-archive",
                repository.update("talk-1", talk, ignored -> true).format());
        var error = assertThrows(
                jakarta.ws.rs.WebApplicationException.class,
                () -> repository.update("talk-1", talk.withFormat("unknown"), ignored -> true));
        assertEquals(400, error.getResponse().getStatus());
    }

    private TalkRepository repository;
    private CollectionReference collection;
    private QuerySnapshot snapshot;

    @Test
    public void selectedConferenceAlwaysUsesCurrentCatalogueInformation() throws Exception {
        DocumentReference talkRef = Mockito.mock(DocumentReference.class);
        DocumentSnapshot talkDoc = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(collection.document("talk")).thenReturn(talkRef);
        Mockito.when(talkRef.get()).thenReturn(ApiFutures.immediateFuture(talkDoc));
        Mockito.when(talkDoc.exists()).thenReturn(true);
        Mockito.when(talkDoc.toObject(Talk.class))
                .thenReturn(
                        new Talk("talk", "Title", "Abstract").withConference(new Conference("conf", "Old name", null)));
        CollectionReference conferences = Mockito.mock(CollectionReference.class);
        DocumentReference conferenceRef = Mockito.mock(DocumentReference.class);
        DocumentSnapshot conferenceDoc = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferences);
        Mockito.when(conferences.document("conf")).thenReturn(conferenceRef);
        Mockito.when(conferenceRef.get()).thenReturn(ApiFutures.immediateFuture(conferenceDoc));
        Mockito.when(conferenceDoc.exists()).thenReturn(true);
        Mockito.when(conferenceDoc.getReference()).thenReturn(conferenceRef);
        Mockito.when(conferenceDoc.getLong("submittedTalksAmount")).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong("acceptedTalksAmount")).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong(ConferenceCounters.PENDING_FIELD)).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong(ConferenceCounters.REJECTED_FIELD)).thenReturn(0L);
        Mockito.when(conferenceDoc.toObject(Conference.class)).thenReturn(new Conference("conf", "Current name", null));
        assertEquals("Current name", repository.findById("talk").conference().name());
    }

    @Test
    public void creatingATalkStoresOnlyTheSelectedConferenceId() throws Exception {
        DocumentReference talkRef = Mockito.mock(DocumentReference.class);
        Mockito.when(collection.document("talk")).thenReturn(talkRef);
        com.google.cloud.firestore.Transaction transaction = Mockito.mock(com.google.cloud.firestore.Transaction.class);
        CollectionReference conferences = Mockito.mock(CollectionReference.class);
        DocumentReference conferenceRef = Mockito.mock(DocumentReference.class);
        DocumentSnapshot conferenceDoc = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferences);
        Mockito.when(conferences.document("conf")).thenReturn(conferenceRef);
        Mockito.when(transaction.get(conferenceRef)).thenReturn(ApiFutures.immediateFuture(conferenceDoc));
        Mockito.when(conferenceDoc.exists()).thenReturn(true);
        Mockito.when(conferenceDoc.getReference()).thenReturn(conferenceRef);
        Mockito.when(conferenceDoc.getLong("submittedTalksAmount")).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong("acceptedTalksAmount")).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong(ConferenceCounters.PENDING_FIELD)).thenReturn(0L);
        Mockito.when(conferenceDoc.getLong(ConferenceCounters.REJECTED_FIELD)).thenReturn(0L);
        Mockito.when(conferenceDoc.toObject(Conference.class)).thenReturn(new Conference("conf", "Current name", null));
        Mockito.when(repository.firestore.runTransaction(
                        Mockito.any(com.google.cloud.firestore.Transaction.Function.class)))
                .thenAnswer(invocation -> ApiFutures.immediateFuture(
                        ((com.google.cloud.firestore.Transaction.Function<?>) invocation.getArgument(0))
                                .updateCallback(transaction)));
        // The legacy implementation writes the whole object directly.
        Mockito.when(talkRef.set(Mockito.any(Object.class))).thenReturn(ApiFutures.immediateFuture(null));
        repository.create(new Talk("talk", "Title", "Abstract")
                .withFormat("quicky")
                .withConference(new Conference("conf", "Old name", null)));
        org.mockito.ArgumentCaptor<java.util.Map> payload = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        Mockito.verify(transaction).create(Mockito.eq(talkRef), payload.capture());
        assertEquals(java.util.Map.of("id", "conf"), ((java.util.Map<?, ?>) payload.getValue()).get("conference"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "a/b")
    public void migrationKeepsAnUnresolvableConferenceFreeAndPreservesTheSlackDate(String id) throws Exception {
        QueryDocumentSnapshot legacy = Mockito.mock(QueryDocumentSnapshot.class);
        DocumentReference reference = Mockito.mock(DocumentReference.class);
        Mockito.when(legacy.getReference()).thenReturn(reference);
        Mockito.when(legacy.exists()).thenReturn(true);
        var embedded = new java.util.HashMap<String, Object>();
        embedded.put("name", "Community meetup");
        embedded.put("date", java.util.Map.of("start", "2026-09-23"));
        if (id != null) embedded.put("id", id);
        Mockito.when(legacy.get("conference")).thenReturn(embedded);
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(legacy));
        com.google.cloud.firestore.Transaction transaction = Mockito.mock(com.google.cloud.firestore.Transaction.class);
        Mockito.when(transaction.get(reference)).thenReturn(ApiFutures.immediateFuture(legacy));
        Mockito.when(repository.firestore.runTransaction(
                        Mockito.any(com.google.cloud.firestore.Transaction.Function.class)))
                .thenAnswer(invocation -> ApiFutures.immediateFuture(
                        ((com.google.cloud.firestore.Transaction.Function<?>) invocation.getArgument(0))
                                .updateCallback(transaction)));
        assertEquals(1, repository.migrateLegacyConferences());
        org.mockito.ArgumentCaptor<java.util.Map> updates = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        Mockito.verify(transaction).update(Mockito.eq(reference), updates.capture());
        assertEquals(
                java.util.Map.of("name", "Community meetup"), updates.getValue().get("conference"));
        assertEquals("2026-09-23", updates.getValue().get("date"));
    }

    @Test
    public void migrationIgnoresAlreadyMigratedConferenceReferences() throws Exception {
        QueryDocumentSnapshot migrated = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(migrated.get("conference")).thenReturn(java.util.Map.of("id", "conf"));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(migrated));
        assertEquals(0, repository.migrateLegacyConferences());
    }

    @BeforeEach
    public void setUp() throws Exception {
        Firestore firestore = Mockito.mock(Firestore.class);
        collection = Mockito.mock(CollectionReference.class);
        snapshot = Mockito.mock(QuerySnapshot.class);

        Mockito.when(firestore.collection("talks")).thenReturn(collection);
        Mockito.when(collection.get()).thenReturn(ApiFutures.immediateFuture(snapshot));

        repository = new TalkRepository();
        repository.formats = Mockito.mock(TalkFormatRepository.class);
        Mockito.when(repository.formats.read(Mockito.any()))
                .thenReturn(List.of(new com.zenika.thezaurus.model.TalkFormat(
                        "quicky", "Quicky (15 minutes)", com.zenika.thezaurus.model.TalkFormat.Scope.DEFAULT, false)));
        repository.firestore = firestore;
        repository.logger = Mockito.mock(Logger.class);
        repository.collectionPrefix = Optional.empty();
    }

    @Test
    void legacyNormalizationLeavesDeletingConferenceAttachmentsForTheDeletionWorker() throws Exception {
        QueryDocumentSnapshot talk = Mockito.mock(QueryDocumentSnapshot.class);
        DocumentReference reference = Mockito.mock(DocumentReference.class);
        Mockito.when(talk.getReference()).thenReturn(reference);
        Mockito.when(talk.exists()).thenReturn(true);
        Mockito.when(talk.get("conference")).thenReturn(java.util.Map.of("id", "conf", "name", "Conference"));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(talk));
        var transaction = Mockito.mock(Transaction.class);
        Mockito.when(transaction.get(reference)).thenReturn(ApiFutures.immediateFuture(talk));
        var conferences = Mockito.mock(CollectionReference.class);
        var conferenceRef = Mockito.mock(DocumentReference.class);
        var conference = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(repository.firestore.collection("conferences")).thenReturn(conferences);
        Mockito.when(conferences.document("conf")).thenReturn(conferenceRef);
        Mockito.when(transaction.get(conferenceRef)).thenReturn(ApiFutures.immediateFuture(conference));
        Mockito.when(conference.exists()).thenReturn(true);
        Mockito.when(conference.getBoolean("deleting")).thenReturn(true);
        Mockito.when(repository.firestore.runTransaction(Mockito.any(Transaction.Function.class)))
                .thenAnswer(i -> ApiFutures.immediateFuture(
                        ((Transaction.Function<?>) i.getArgument(0)).updateCallback(transaction)));
        assertEquals(1, repository.migrateLegacyConferences());
        var updates = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        Mockito.verify(transaction).update(Mockito.eq(reference), updates.capture());
        assertEquals(java.util.Map.of("id", "conf"), updates.getValue().get("conference"));
        Mockito.verify(transaction, Mockito.never()).update(Mockito.eq(conferenceRef), Mockito.anyMap());
    }

    // --- Lecture défensive : un document illisible n'interrompt pas la liste --------------------
    @Test
    public void contextPageUsesProjectionLimitAndStableCursor() throws Exception {
        var query = Mockito.mock(com.google.cloud.firestore.Query.class, Mockito.RETURNS_SELF);
        Mockito.when(collection.select("title", "date")).thenReturn(query);
        Mockito.when(query.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        var documents = java.util.stream.IntStream.range(0, 51)
                .mapToObj(index -> {
                    var document = Mockito.mock(QueryDocumentSnapshot.class);
                    Mockito.when(document.getId()).thenReturn("id-" + index);
                    Mockito.when(document.get("title")).thenReturn("Talk " + index);
                    Mockito.when(document.get("date")).thenReturn("2026-09-22");
                    return document;
                })
                .toList();
        Mockito.when(snapshot.getDocuments()).thenReturn(documents);
        var page = repository.findContextOptions("previous");
        assertEquals(50, page.options().size());
        assertEquals("id-49", page.nextCursor());
        assertEquals("Talk 0 — 2026-09-22", page.options().getFirst().label());
        Mockito.verify(query).orderBy(com.google.cloud.firestore.FieldPath.documentId());
        Mockito.verify(query).startAfter("previous");
        Mockito.verify(query).limit(51);
        Mockito.verify(collection, Mockito.never()).get();
        Mockito.when(snapshot.getDocuments()).thenReturn(documents.subList(0, 1));
        assertNull(repository.findContextOptions(null).nextCursor());
    }

    // Une conférence embarquée dans un talk peut comporter des données mal formées : la
    // désérialisation du talk est ignorée sans faire échouer la lecture des autres éléments.

    @Test
    public void findAllSkipsADocumentThatFailsToDeserializeInsteadOfFailingTheWholeList() throws Exception {
        QueryDocumentSnapshot broken = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(broken.getId()).thenReturn("broken-id");
        Mockito.when(broken.toObject(Talk.class)).thenThrow(new RuntimeException("format inattendu"));

        Talk valid = new Talk("ok-id", "Un talk", "Description");
        QueryDocumentSnapshot okDoc = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(okDoc.toObject(Talk.class)).thenReturn(valid);

        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(broken, okDoc));

        List<Talk> result = repository.findAll();

        assertEquals(List.of(valid), result);
    }

    @Test
    public void findAllOnAllDocumentsBrokenReturnsAnEmptyListRatherThanThrowing() throws Exception {
        QueryDocumentSnapshot broken = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(broken.getId()).thenReturn("broken-id");
        Mockito.when(broken.toObject(Talk.class)).thenThrow(new RuntimeException("format inattendu"));
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(broken));

        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    public void findByIdReturnsNullRatherThanThrowingOnADeserializationFailure() throws Exception {
        DocumentReference docRef = Mockito.mock(DocumentReference.class);
        DocumentSnapshot document = Mockito.mock(DocumentSnapshot.class);
        Mockito.when(document.exists()).thenReturn(true);
        Mockito.when(document.getId()).thenReturn("broken-id");
        Mockito.when(document.toObject(Talk.class)).thenThrow(new RuntimeException("format inattendu"));
        Mockito.when(docRef.get()).thenReturn(ApiFutures.immediateFuture(document));
        Mockito.when(collection.document("broken-id")).thenReturn(docRef);

        assertNull(repository.findById("broken-id"));
    }

    @Test
    public void findFeedbackReminderCandidatesQueriesOnlyUnsentAcceptedOrDoneTalks() throws Exception {
        var query = Mockito.mock(com.google.cloud.firestore.Query.class);
        var visibilityQuery = Mockito.mock(com.google.cloud.firestore.Query.class);
        var statusQuery = Mockito.mock(com.google.cloud.firestore.Query.class);
        var dateQuery = Mockito.mock(com.google.cloud.firestore.Query.class);
        LocalDate today = LocalDate.of(2026, 10, 5);
        Mockito.when(collection.whereEqualTo("feedbackReminderSent", false)).thenReturn(query);
        Mockito.when(query.whereEqualTo("visibility", "PUBLIC")).thenReturn(visibilityQuery);
        Mockito.when(visibilityQuery.whereIn("status", List.of(TalkStatus.ACCEPTED.name(), TalkStatus.DONE.name())))
                .thenReturn(statusQuery);
        Mockito.when(statusQuery.whereLessThan("date", "2026-10-05")).thenReturn(dateQuery);
        Mockito.when(dateQuery.get()).thenReturn(ApiFutures.immediateFuture(snapshot));

        Talk valid = new Talk("cand-1", "Titre", "Description");
        QueryDocumentSnapshot doc = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(doc.toObject(Talk.class)).thenReturn(valid);
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(doc));

        List<Talk> candidates = repository.findFeedbackReminderCandidates(today);

        assertEquals(List.of(valid), candidates);
        Mockito.verify(collection).whereEqualTo("feedbackReminderSent", false);
        Mockito.verify(query).whereEqualTo("visibility", "PUBLIC");
        Mockito.verify(visibilityQuery).whereIn("status", List.of(TalkStatus.ACCEPTED.name(), TalkStatus.DONE.name()));
        Mockito.verify(statusQuery).whereLessThan("date", "2026-10-05");
    }

    @Test
    public void migrateFeedbackReminderSentSetsFalseOnDocumentsWithoutTheMarker() throws Exception {
        WriteBatch batch = Mockito.mock(WriteBatch.class);
        Mockito.when(repository.firestore.batch()).thenReturn(batch);
        Mockito.when(batch.commit()).thenReturn(ApiFutures.immediateFuture(List.of(Mockito.mock(WriteResult.class))));

        DocumentReference refMissing = Mockito.mock(DocumentReference.class);
        QueryDocumentSnapshot docMissing = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(docMissing.contains("feedbackReminderSent")).thenReturn(false);
        Mockito.when(docMissing.getReference()).thenReturn(refMissing);

        DocumentReference refNull = Mockito.mock(DocumentReference.class);
        QueryDocumentSnapshot docNull = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(docNull.contains("feedbackReminderSent")).thenReturn(true);
        Mockito.when(docNull.get("feedbackReminderSent")).thenReturn(null);
        Mockito.when(docNull.getReference()).thenReturn(refNull);

        QueryDocumentSnapshot docFalse = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(docFalse.contains("feedbackReminderSent")).thenReturn(true);
        Mockito.when(docFalse.get("feedbackReminderSent")).thenReturn(false);

        QueryDocumentSnapshot docTrue = Mockito.mock(QueryDocumentSnapshot.class);
        Mockito.when(docTrue.contains("feedbackReminderSent")).thenReturn(true);
        Mockito.when(docTrue.get("feedbackReminderSent")).thenReturn(true);

        Mockito.when(snapshot.getDocuments()).thenReturn(List.of(docMissing, docNull, docFalse, docTrue));

        int migrated = repository.migrateFeedbackReminderSent();

        assertEquals(2, migrated);
        Mockito.verify(batch).update(refMissing, "feedbackReminderSent", false);
        Mockito.verify(batch).update(refNull, "feedbackReminderSent", false);
        Mockito.verify(batch).commit();
    }

    @Test
    public void migrateFeedbackReminderSentCommitsInBatchesOf500() throws Exception {
        WriteBatch batch1 = Mockito.mock(WriteBatch.class);
        WriteBatch batch2 = Mockito.mock(WriteBatch.class);
        Mockito.when(repository.firestore.batch()).thenReturn(batch1, batch2);
        Mockito.when(batch1.commit()).thenReturn(ApiFutures.immediateFuture(List.of(Mockito.mock(WriteResult.class))));
        Mockito.when(batch2.commit()).thenReturn(ApiFutures.immediateFuture(List.of(Mockito.mock(WriteResult.class))));

        List<QueryDocumentSnapshot> docs = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            QueryDocumentSnapshot doc = Mockito.mock(QueryDocumentSnapshot.class);
            DocumentReference ref = Mockito.mock(DocumentReference.class);
            Mockito.when(doc.contains("feedbackReminderSent")).thenReturn(false);
            Mockito.when(doc.getReference()).thenReturn(ref);
            docs.add(doc);
        }
        Mockito.when(snapshot.getDocuments()).thenReturn(docs);

        int migrated = repository.migrateFeedbackReminderSent();

        assertEquals(501, migrated);
        Mockito.verify(batch1).commit();
        Mockito.verify(batch2).commit();
    }

    @Test
    public void migrateFeedbackReminderSentOnEmptyCollection() throws Exception {
        WriteBatch batch = Mockito.mock(WriteBatch.class);
        Mockito.when(repository.firestore.batch()).thenReturn(batch);
        Mockito.when(snapshot.getDocuments()).thenReturn(List.of());

        int migrated = repository.migrateFeedbackReminderSent();

        assertEquals(0, migrated);
        Mockito.verifyNoInteractions(batch);
    }
}
