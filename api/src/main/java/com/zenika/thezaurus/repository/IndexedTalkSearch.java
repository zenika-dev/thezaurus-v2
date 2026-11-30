package com.zenika.thezaurus.repository;

import com.google.cloud.firestore.DocumentChange;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.ListenerRegistration;
import com.google.common.base.Suppliers;
import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilterOptions;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.util.TextSearch;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import org.apache.lucene.store.AlreadyClosedException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@ApplicationScoped
public class IndexedTalkSearch {
    private static final int INDEX_BATCH_SIZE = 250;
    private static final Logger LOG = Logger.getLogger(IndexedTalkSearch.class);

    @Inject
    TalkRepository repository;

    @Inject
    Firestore firestore;

    @ConfigProperty(name = "thezaurus.talk-search.enabled")
    boolean enabled;

    @ConfigProperty(name = "thezaurus.firestore.collection.prefix")
    Optional<String> prefix;

    private final AtomicLong remoteRevision = new AtomicLong();
    private final AtomicBoolean watchFailed = new AtomicBoolean();
    private final AtomicBoolean rebuild = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private long refreshRetryAfter;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
    private final List<ListenerRegistration> listeners = new ArrayList<>(2);
    private final Map<TalkRepository.SearchChange, Long> pending = new HashMap<>();
    private final Map<String, Map<String, Object>> conferenceFields = new HashMap<>();
    private long changeSequence;

    private volatile Snapshot snapshot;
    private LuceneTalkIndex index = new LuceneTalkIndex();
    private ScheduledExecutorService executor;
    private boolean failed;
    private boolean reconcile;

    void start(@Observes StartupEvent event) {
        if (!enabled) {
            return;
        }
        repository.onSearchChange(this::queueChange);
        executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("talk-search-sync").factory());
        executor.scheduleWithFixedDelay(this::refresh, 0, 1, TimeUnit.SECONDS);
    }

    void stop(@Observes ShutdownEvent event) {
        if (executor == null || !stopped.compareAndSet(false, true)) {
            return;
        }
        executor.shutdownNow();
        repository.onSearchChange(change -> {});
        synchronized (listeners) {
            removeListeners();
            pending.clear();
        }
        // A Firestore read may finish later, but it cannot publish after stopped is set.
        var write = lock.writeLock();
        write.lock();
        try {
            snapshot = null;
            index.close();
        } catch (IOException failure) {
            LOG.warn("Fermeture de l’index des talks impossible", failure);
        } finally {
            write.unlock();
        }
    }

    public boolean isReady() {
        return isReady(snapshot);
    }

    private boolean isReady(Snapshot current) {
        return current != null
                && !stopped.get()
                && !rebuild.get()
                && !watchFailed.get()
                && current.revision().equals(revision());
    }

    public Optional<TalkFilterOptions> findFilterOptions() {
        Snapshot current = snapshot;
        return isReady(current) ? Optional.of(current.options().get()) : Optional.empty();
    }

    public Optional<PagedResult<Talk>> find(TalkSearchQuery criteria) {
        var read = lock.readLock();
        if (!isReady()) {
            return Optional.empty();
        }
        try {
            read.lockInterruptibly();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        try {
            if (!isReady()) {
                return Optional.empty();
            }
            var current = snapshot;
            var text = TextSearch.prepare(criteria.text());
            var plan = TalkSearchFields.plan(criteria, text);
            PagedResult<Talk> result = plan.verify() || criteria.pageSize() <= 0 || current.exactSort()
                    ? verifyCandidates(current, plan.clauses(), criteria, text)
                    : indexedPage(current, plan.clauses(), Math.max(0, criteria.page()), criteria.pageSize());
            // V1 writers can change the breakdown without writing the conference document.
            // Read those pages from Firestore so all embedded counters are recalculated together.
            for (Talk talk : result.items()) {
                var source = current.documents().get(talk.id());
                if (source == null || source.legacyConference()) return Optional.empty();
            }
            return Optional.of(result);
        } catch (IOException | AlreadyClosedException failure) {
            if (rebuild.compareAndSet(false, true)) {
                LOG.warn("Index Lucene indisponible, repli sur Firestore", failure);
            }
            return Optional.empty();
        } catch (RuntimeException failure) {
            LOG.debug("Recherche Lucene interrompue, repli sur Firestore", failure);
            return Optional.empty();
        } finally {
            read.unlock();
        }
    }

    private PagedResult<Talk> indexedPage(Snapshot current, List<TalkSearchFields.Clause> filter, int page, int size)
            throws IOException {
        long offset = (long) page * size;
        var hits = index.search(filter, Math.min(offset, current.documents().size()), size);
        if (hits.ids().size() != Math.min(size, Math.max(0L, hits.total() - offset))) {
            throw new IOException("Page indexée incomplète");
        }
        var talks = new ArrayList<Talk>(hits.ids().size());
        for (String id : hits.ids()) {
            talks.add(document(current, id).resolved());
        }
        return new PagedResult<>(
                List.copyOf(talks), hits.total(), page, size, (int) Math.ceil((double) hits.total() / size));
    }

    private PagedResult<Talk> verifyCandidates(
            Snapshot current, List<TalkSearchFields.Clause> filter, TalkSearchQuery criteria, TextSearch.Query text)
            throws IOException {
        if (filter.isEmpty() && text.isEmpty()) {
            // No Lucene clause can narrow the candidates. Use the projection and preserve Firestore tie order.
            var matches = current.documents().values().stream()
                    .filter(document -> criteria.matchesFilters(document.stored()))
                    .sorted(Comparator.comparing(TalkRepository.SearchDocument::resolved, repository::compareTalks)
                            .thenComparing(TalkRepository.SearchDocument::id, TalkRepository::compareDocumentIds))
                    .map(TalkRepository.SearchDocument::resolved)
                    .toList();
            return PagedResult.of(matches, criteria.page(), criteria.pageSize());
        }

        var matches = new ArrayList<Talk>();
        var conferenceMatches = new ArrayList<Talk>();
        index.visitCandidates(filter, id -> {
            var document = document(current, id);
            Talk talk = document.stored();
            if (!criteria.matchesFilters(talk)) {
                return;
            }
            var searchable = new TalkSearchText(talk);
            if (searchable.matchesDirectly(text)) {
                matches.add(document.resolved());
            } else if (searchable.hasLinkedConference()
                    && searchable.matches(text, TalkSearchFields.conferenceName(document))) {
                // Keep the existing order for equal date/title when a match needs the linked conference.
                conferenceMatches.add(document.resolved());
            }
        });
        matches.addAll(conferenceMatches);
        matches.sort(repository::compareTalks);
        return PagedResult.of(matches, criteria.page(), criteria.pageSize());
    }

    private TalkRepository.SearchDocument document(Snapshot current, String id) throws IOException {
        var result = current.documents().get(id);
        if (result == null) {
            throw new IOException("Document absent de la projection de recherche");
        }
        return result;
    }

    private void refresh() {
        if (stopped.get() || waitingUntil(refreshRetryAfter)) {
            return;
        }
        try {
            ensureWatching();
            Revision target;
            Map<TalkRepository.SearchChange, Long> changes;
            synchronized (listeners) {
                if (isReady() && pending.isEmpty()) {
                    return;
                }
                target = revision();
                changes = Map.copyOf(pending);
            }
            Snapshot previous = snapshot;
            boolean full = previous == null || reconcile || rebuild.get() || changes.isEmpty();
            Set<String> ids = full ? Set.of() : affectedTalks(previous, changes.keySet());
            var documents =
                    full ? new HashMap<String, TalkRepository.SearchDocument>() : new HashMap<>(previous.documents());
            ids.forEach(documents::remove);
            var refreshed = full ? repository.searchDocuments() : readDelta(previous, ids, changes.keySet());
            for (var document : refreshed) {
                documents.put(document.id(), document);
            }
            if (stopped.get() || !target.equals(revision())) {
                return;
            }
            if (!publish(target, documents, full ? documents.keySet() : ids, full)) {
                return;
            }
            synchronized (listeners) {
                changes.forEach(pending::remove);
                reconcile = false;
            }
            if (failed) {
                LOG.info("Index de recherche rétabli");
                failed = false;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            rebuild.set(true);
            refreshRetryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            if (!failed) {
                LOG.warn("Synchronisation de l’index indisponible, repli sur Firestore", failure);
                failed = true;
            }
        }
    }

    private List<TalkRepository.SearchDocument> readDelta(
            Snapshot previous, Set<String> affected, Set<TalkRepository.SearchChange> changes)
            throws ExecutionException, InterruptedException {
        var changedTalks = new HashSet<String>();
        for (var change : changes) {
            if (!change.conference()) {
                changedTalks.add(change.id());
            }
        }
        var retained = affected.stream()
                .filter(id -> !changedTalks.contains(id))
                .map(previous.documents()::get)
                .toList();
        return repository.searchDocuments(changedTalks, retained);
    }

    private Set<String> affectedTalks(Snapshot previous, Set<TalkRepository.SearchChange> changes) {
        var ids = new HashSet<String>();
        var conferenceIds = new HashSet<String>();
        for (var change : changes) {
            (change.conference() ? conferenceIds : ids).add(change.id());
        }
        if (!conferenceIds.isEmpty()) {
            for (var document : previous.documents().values()) {
                if (conferenceIds.contains(TalkRepository.linkedConferenceId(document.stored()))) {
                    ids.add(document.id());
                }
            }
        }
        return ids;
    }

    private void queueChange(TalkRepository.SearchChange change) {
        synchronized (listeners) {
            if (!stopped.get()) {
                recordChange(change, true);
            }
        }
    }

    // All pending changes need their own sequence even when they do not invalidate the index.
    private void recordChange(TalkRepository.SearchChange change, boolean invalidatesSearch) {
        pending.put(change, ++changeSequence);
        if (invalidatesSearch) remoteRevision.incrementAndGet();
    }

    private boolean conferenceChangeInvalidatesSearch(DocumentChange change) {
        var document = change.getDocument();
        if (change.getType() == DocumentChange.Type.REMOVED) {
            conferenceFields.remove(document.getId());
            return true;
        }
        var fields = new HashMap<>(document.getData());
        fields.keySet()
                .removeAll(Set.of(
                        ConferenceCounters.SUBMITTED_FIELD,
                        ConferenceCounters.ACCEPTED_FIELD,
                        ConferenceCounters.PENDING_FIELD,
                        ConferenceCounters.REJECTED_FIELD));
        var previous = conferenceFields.put(document.getId(), fields);
        return change.getType() != DocumentChange.Type.MODIFIED || !fields.equals(previous);
    }

    private void ensureWatching() {
        synchronized (listeners) {
            if (stopped.get()) {
                return;
            }
            boolean retry = watchFailed.getAndSet(false);
            if (listeners.size() == 2 && !retry) {
                return;
            }
            removeListeners();
            reconcile = true;
            remoteRevision.incrementAndGet();
            watch(FirestoreCollections.talks(prefix), false);
            watch(FirestoreCollections.conferences(prefix), true);
        }
    }

    private void watch(String collection, boolean conference) {
        listeners.add(firestore.collection(collection).addSnapshotListener((update, error) -> {
            synchronized (listeners) {
                if (stopped.get()) {
                    return;
                }
                if (error != null) {
                    watchFailed.set(true);
                    remoteRevision.incrementAndGet();
                } else {
                    for (var change : update.getDocumentChanges()) {
                        var key = new TalkRepository.SearchChange(
                                change.getDocument().getId(), conference);
                        recordChange(key, !conference || conferenceChangeInvalidatesSearch(change));
                    }
                }
            }
        }));
    }

    private void removeListeners() {
        for (var listener : listeners) {
            try {
                listener.remove();
            } catch (RuntimeException failure) {
                LOG.warn("Fermeture d’une écoute Firestore impossible", failure);
            }
        }
        listeners.clear();
        conferenceFields.clear();
    }

    private boolean publish(
            Revision target,
            Map<String, TalkRepository.SearchDocument> documents,
            Set<String> candidateIds,
            boolean full)
            throws IOException, InterruptedException {
        Snapshot previous = snapshot;
        boolean reset = rebuild.get();
        var mutation = candidateIds.stream()
                .sorted()
                .map(documents::get)
                .filter(java.util.Objects::nonNull)
                .filter(document -> reset
                        || previous == null
                        || hasSearchChanges(previous.documents().get(document.id()), document))
                .toList();
        var removed = previous == null || reset
                ? List.<String>of()
                : (full ? previous.documents().keySet() : candidateIds)
                        .stream()
                                .filter(id -> !documents.containsKey(id)
                                        && previous.documents().containsKey(id))
                                .toList();
        boolean sameStoredTalks = previous != null
                && !full
                && !reset
                && removed.isEmpty()
                && candidateIds.stream().allMatch(id -> {
                    var existing = previous.documents().get(id);
                    var updated = documents.get(id);
                    return existing != null && updated != null && existing.stored() == updated.stored();
                });
        var immutableDocuments = Map.copyOf(documents);
        var next = new Snapshot(
                target,
                immutableDocuments,
                sameStoredTalks
                        ? previous.exactSort()
                        : documents.values().stream()
                                .anyMatch(document -> TalkSearchFields.needsExactSort(document.stored())),
                sameStoredTalks
                        ? previous.options()
                        : Suppliers.memoize(() -> TalkRepository.filterOptions(immutableDocuments.values().stream()
                                .sorted(Comparator.comparing(
                                        TalkRepository.SearchDocument::id, TalkRepository::compareDocumentIds))
                                .map(TalkRepository.SearchDocument::stored)
                                .toList())));
        if (previous == null || reset) {
            return installRebuiltIndex(target, documents, next);
        }

        var write = lock.writeLock();
        write.lockInterruptibly();
        try {
            if (stopped.get() || rebuild.get() || !target.equals(revision())) {
                return false;
            }
            boolean indexChanged = !removed.isEmpty();
            for (String id : removed) {
                index.delete(id);
            }
            for (int i = 0; i < mutation.size(); i += INDEX_BATCH_SIZE) {
                if (stopped.get()) {
                    return false;
                }
                var batch = mutation.subList(i, Math.min(i + INDEX_BATCH_SIZE, mutation.size())).stream()
                        .map(TalkSearchFields::document)
                        .filter(fields -> {
                            var existing = previous.documents().get(fields.get("id"));
                            return existing == null || !fields.equals(TalkSearchFields.document(existing));
                        })
                        .toList();
                if (!batch.isEmpty()) {
                    index.upsert(batch);
                    indexChanged = true;
                }
            }
            if (indexChanged) index.publish();
            snapshot = next;
            rebuild.set(false);
            return true;
        } catch (IOException | RuntimeException failure) {
            rebuild.set(true);
            throw failure;
        } finally {
            write.unlock();
        }
    }

    private boolean installRebuiltIndex(
            Revision target, Map<String, TalkRepository.SearchDocument> documents, Snapshot next)
            throws IOException, InterruptedException {
        long started = System.nanoTime();
        var replacement = new LuceneTalkIndex();
        LuceneTalkIndex retired = replacement;
        try {
            replacement.create();
            var ordered = documents.values().stream()
                    .sorted(Comparator.comparing(TalkRepository.SearchDocument::id))
                    .toList();
            for (int i = 0; i < ordered.size(); i += INDEX_BATCH_SIZE) {
                if (stopped.get() || !target.equals(revision())) {
                    return false;
                }
                replacement.upsert(ordered.subList(i, Math.min(i + INDEX_BATCH_SIZE, ordered.size())).stream()
                        .map(TalkSearchFields::document)
                        .toList());
            }
            replacement.publish();
            long bytes = replacement.indexBytes();

            var write = lock.writeLock();
            write.lockInterruptibly();
            try {
                if (stopped.get() || !target.equals(revision())) {
                    return false;
                }
                retired = index;
                index = replacement;
                snapshot = next;
                rebuild.set(false);
            } finally {
                write.unlock();
            }
            LOG.infov(
                    "LUCENE_INDEX docs={0} bytes={1} ms={2}",
                    documents.size(), bytes, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return true;
        } finally {
            try {
                retired.close();
            } catch (IOException failure) {
                LOG.warn("Fermeture d’une génération Lucene impossible", failure);
            }
        }
    }

    private static boolean hasSearchChanges(
            TalkRepository.SearchDocument previous, TalkRepository.SearchDocument updated) {
        // Conference-only refreshes reuse the stored talk instance. Its resolved payload can change
        // without affecting Lucene, where the only indexed conference field is its name.
        return previous == null
                || previous.stored() != updated.stored()
                || !TalkSearchFields.conferenceName(previous).equals(TalkSearchFields.conferenceName(updated));
    }

    private Revision revision() {
        return new Revision(repository.searchRevision(), remoteRevision.get());
    }

    private static boolean waitingUntil(long deadline) {
        return deadline != 0 && System.nanoTime() - deadline < 0;
    }

    private record Revision(long local, long remote) {}

    private record Snapshot(
            Revision revision,
            Map<String, TalkRepository.SearchDocument> documents,
            boolean exactSort,
            Supplier<TalkFilterOptions> options) {}
}
