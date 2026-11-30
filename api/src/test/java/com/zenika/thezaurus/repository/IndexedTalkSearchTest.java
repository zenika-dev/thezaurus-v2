package com.zenika.thezaurus.repository;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentChange;
import com.google.cloud.firestore.EventListener;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.ListenerRegistration;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilterQuery;
import com.zenika.thezaurus.model.TalkSearchQuery;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class IndexedTalkSearchTest {
    @Test
    void staleSnapshotFallsBackWhilePublicationHoldsTheWriteLock() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(mock(ListenerRegistration.class));
        when(search.repository.searchDocuments()).thenReturn(List.of());
        var listener = new AtomicReference<Consumer<TalkRepository.SearchChange>>();
        doAnswer(call -> {
                    listener.set(call.getArgument(0));
                    return null;
                })
                .when(search.repository)
                .onSearchChange(ArgumentMatchers.any());
        var publishing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var updated = mock(Talk.class);
        when(updated.title()).thenReturn((String) null).thenAnswer(call -> {
            publishing.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return "Titre indexé";
        });
        var changed = new TalkRepository.SearchDocument("updated", updated, updated);
        when(search.repository.searchDocuments(Set.of("updated"), Set.of(), Map.of()))
                .thenReturn(List.of(changed));

        search.start(null);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!search.isReady() && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
                assertTrue(search.isReady());
                listener.get().accept(new TalkRepository.SearchChange("updated", false));
                assertTrue(publishing.await(5, TimeUnit.SECONDS));
                var request = executor.submit(() -> search.find(new TalkSearchQuery(0, 10, null, null, "", null)));
                assertTrue(request.get(2, TimeUnit.SECONDS).isEmpty());
            } finally {
                release.countDown();
            }
        } finally {
            search.stop(null);
        }
    }

    @Test
    void counterUpdatesKeepSearchAvailableWhileConferencePayloadRefreshes() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        var listener = new AtomicReference<EventListener<QuerySnapshot>>();
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(mock(ListenerRegistration.class))
                .thenAnswer(call -> {
                    listener.set(call.getArgument(0));
                    listener.get().onEvent(conferenceEvent(DocumentChange.Type.ADDED, "Devoxx", 1), null);
                    return mock(ListenerRegistration.class);
                });
        var conference = new Conference("conference", "Devoxx", null);
        var talk = new Talk("match", "Talk", "Description").withConference(conference);
        var previous = new TalkRepository.SearchDocument(talk.id(), talk, talk);
        when(search.repository.searchDocuments()).thenReturn(List.of(previous));
        var readingPayload = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(search.repository.searchDocuments(Set.of(), Set.of("conference"), Map.of(talk.id(), previous)))
                .thenAnswer(call -> {
                    readingPayload.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                    return List.of(previous);
                });

        search.start(null);
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!search.isReady() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(search.isReady());
            listener.get().onEvent(conferenceEvent(DocumentChange.Type.MODIFIED, "Devoxx", 2), null);
            assertTrue(readingPayload.await(5, TimeUnit.SECONDS));
            var criteria = new TalkSearchQuery(0, 10, null, null, "Devoxx", null);
            assertTrue(search.find(criteria).orElseThrow().items().contains(talk));
            listener.get().onEvent(conferenceEvent(DocumentChange.Type.MODIFIED, "Mixit", 2), null);
            assertTrue(search.find(criteria).isEmpty());
        } finally {
            release.countDown();
            search.stop(null);
        }
    }

    private QuerySnapshot conferenceEvent(DocumentChange.Type type, String name, int accepted) {
        var document = mock(QueryDocumentSnapshot.class);
        when(document.getId()).thenReturn("conference");
        when(document.getData()).thenReturn(Map.of("name", name, ConferenceCounters.ACCEPTED_FIELD, accepted));
        var change = mock(DocumentChange.class);
        when(change.getType()).thenReturn(type);
        when(change.getDocument()).thenReturn(document);
        var snapshot = mock(QuerySnapshot.class);
        when(snapshot.getDocumentChanges()).thenReturn(List.of(change));
        return snapshot;
    }

    @Test
    void keepsTheAdmittedSnapshotWhenAWriteArrivesDuringTheSearch() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(mock(ListenerRegistration.class));
        var revision = new AtomicLong();
        when(search.repository.searchRevision()).thenAnswer(call -> revision.get());
        var talk = new Talk("match", "Test de synchronisation", "Description");
        when(search.repository.searchDocuments())
                .thenReturn(List.of(new TalkRepository.SearchDocument(talk.id(), talk, talk)));
        var filters = mock(TalkFilterQuery.class);
        when(filters.test(talk)).thenAnswer(call -> {
            revision.incrementAndGet();
            return true;
        });

        search.start(null);
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!search.isReady() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(search.isReady());
            var query = new TalkSearchQuery(0, 10, null, null, "test", null, filters);
            assertTrue(search.find(query).orElseThrow().items().contains(talk));
        } finally {
            search.stop(null);
        }
    }

    @Test
    void refreshesOnlyTheTalkReportedByALocalChange() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(mock(ListenerRegistration.class));
        when(search.repository.searchDocuments()).thenReturn(List.of());
        var listener = new AtomicReference<Consumer<TalkRepository.SearchChange>>();
        doAnswer(call -> {
                    listener.set(call.getArgument(0));
                    return null;
                })
                .when(search.repository)
                .onSearchChange(ArgumentMatchers.any());

        search.start(null);
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!search.isReady() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(search.isReady());
            listener.get().accept(new TalkRepository.SearchChange("updated", false));
            verify(search.repository, timeout(5000)).searchDocuments(Set.of("updated"), Set.of(), Map.of());
            verify(search.repository).searchDocuments();
        } finally {
            search.stop(null);
        }
    }

    @Test
    void skipsIndexingAReadThatWasSupersededByAWrite() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(mock(ListenerRegistration.class));
        var revision = new AtomicLong();
        when(search.repository.searchRevision()).thenAnswer(call -> revision.get());
        var staleTalk = mock(Talk.class);
        var reread = new CountDownLatch(1);
        when(search.repository.searchDocuments())
                .thenAnswer(call -> {
                    revision.incrementAndGet();
                    return List.of(new TalkRepository.SearchDocument("obsolete", staleTalk, staleTalk));
                })
                .thenAnswer(call -> {
                    reread.countDown();
                    return List.of();
                });

        search.start(null);
        try {
            assertTrue(reread.await(5, TimeUnit.SECONDS));
            verify(staleTalk, never()).title();
        } finally {
            search.stop(null);
        }
    }

    @Test
    void removesBothListenersWhenFirestoreReadCannotBeInterrupted() throws Exception {
        var search = new IndexedTalkSearch();
        search.enabled = true;
        search.prefix = Optional.empty();
        search.firestore = mock(Firestore.class);
        search.repository = mock(TalkRepository.class);
        var collection = mock(CollectionReference.class);
        var talksListener = mock(ListenerRegistration.class);
        var conferencesListener = mock(ListenerRegistration.class);
        when(search.firestore.collection(anyString())).thenReturn(collection);
        when(collection.addSnapshotListener(ArgumentMatchers.<EventListener<QuerySnapshot>>any()))
                .thenReturn(talksListener, conferencesListener);

        var readStarted = new CountDownLatch(1);
        var releaseRead = new CountDownLatch(1);
        when(search.repository.searchDocuments()).thenAnswer(call -> {
            readStarted.countDown();
            while (true) {
                try {
                    releaseRead.await();
                    return List.of();
                } catch (InterruptedException ignored) {
                    // Simulate a Firestore read that has not yet acknowledged cancellation.
                }
            }
        });

        search.start(null);
        try {
            assertTrue(readStarted.await(5, TimeUnit.SECONDS));
            search.stop(null);
            verify(talksListener).remove();
            verify(conferencesListener).remove();
        } finally {
            releaseRead.countDown();
        }
    }
}
