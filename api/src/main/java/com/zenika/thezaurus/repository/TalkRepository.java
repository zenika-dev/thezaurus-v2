package com.zenika.thezaurus.repository;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldMask;
import com.google.cloud.firestore.FieldPath;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.WriteBatch;
import com.google.cloud.firestore.encoding.CustomClassMapper;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.zenika.thezaurus.exception.ThezaurusException;
import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.ConferenceTalkStatus;
import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkFilterOptions;
import com.zenika.thezaurus.model.TalkFilterQuery;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.model.TemplateContextOption;
import com.zenika.thezaurus.model.TemplateContextPage;
import com.zenika.thezaurus.model.Visibility;
import com.zenika.thezaurus.util.TextSearch;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@ApplicationScoped
public class TalkRepository {

    @Inject
    Firestore firestore;

    @Inject
    Logger logger;

    @Inject
    @ConfigProperty(name = "thezaurus.firestore.collection.prefix")
    Optional<String> collectionPrefix;

    private static final int BATCH_SIZE = 500;
    private static final int MAX_QUERY_DISJUNCTIONS = 30;
    private static final int MAX_QUERY_FILTERS = 100;
    private static final int MAX_INDEXED_VALUE_BYTES = 1500;
    private static final Set<String> EXACT_QUERY_FIELDS = Set.of("office", "format", "language");
    private static final Set<String> TEXT_PRESENCE_QUERY_FIELDS = Set.of("notes", "slides", "replay", "language");
    private static final String FILTER_OPTIONS_KEY = "filter-options";

    private final Object optionsLock = new Object();
    private final ReentrantLock optionsLoadLock = new ReentrantLock();
    private final AtomicLong searchRevision = new AtomicLong();
    private volatile Consumer<SearchChange> searchChanges = change -> {};
    private final Cache<String, TalkFilterOptions> filterOptionsCache = CacheBuilder.newBuilder()
            .expireAfterWrite(java.time.Duration.ofSeconds(30))
            .build();
    private long filterOptionsCacheGeneration;

    private String getCollectionName() {
        return FirestoreCollections.talks(collectionPrefix);
    }

    public List<Talk> findAll() throws ExecutionException, InterruptedException {
        ApiFuture<QuerySnapshot> query =
                firestore.collection(getCollectionName()).get();
        QuerySnapshot querySnapshot = query.get();
        List<Talk> result = new ArrayList<>();
        Map<String, Conference> conferences = new HashMap<>();
        for (DocumentSnapshot document : querySnapshot.getDocuments()) {
            Talk talk = toTalkOrNull(document);
            if (talk != null) result.add(resolveConference(talk, conferences));
        }
        return result;
    }

    long searchRevision() {
        return searchRevision.get();
    }

    void onSearchChange(Consumer<SearchChange> consumer) {
        searchChanges = consumer;
    }

    record SearchChange(String id, boolean conference) {}

    List<SearchDocument> searchDocuments() throws ExecutionException, InterruptedException {
        return resolveSearchDocuments(readSearchTalks(
                firestore.collection(getCollectionName()).get().get().getDocuments()));
    }

    List<SearchDocument> searchDocuments(
            Set<String> changedTalks, Set<String> changedConferences, Map<String, SearchDocument> previous)
            throws ExecutionException, InterruptedException {
        var talks = readSearchTalks(readDocuments(getCollectionName(), changedTalks));
        var affectedConferences = new HashSet<>(changedConferences);
        for (String id : changedTalks) {
            var before = previous.get(id);
            if (before != null) {
                affectedConferences.add(linkedConferenceId(before.stored()));
            }
            var after = talks.get(id);
            if (after != null) {
                affectedConferences.add(linkedConferenceId(after));
            }
        }
        affectedConferences.remove(null);
        // The talk event can arrive before the event for its conference counters.
        // Refresh both conferences of a moved talk and all talks linked to either.
        if (!affectedConferences.isEmpty()) {
            previous.forEach((id, document) -> {
                if (!changedTalks.contains(id) && affectedConferences.contains(linkedConferenceId(document.stored()))) {
                    talks.put(id, document.stored());
                }
            });
        }
        return resolveSearchDocuments(talks);
    }

    private Map<String, Talk> readSearchTalks(List<? extends DocumentSnapshot> documents) {
        var talks = new LinkedHashMap<String, Talk>();
        for (var document : documents) {
            if (!document.exists()) continue;
            Talk talk = toTalkOrNull(document);
            if (talk != null) {
                talks.put(document.getId(), talk);
            }
        }
        return talks;
    }

    private List<SearchDocument> resolveSearchDocuments(Map<String, Talk> talks)
            throws ExecutionException, InterruptedException {
        var conferenceIds = new LinkedHashSet<String>();
        for (Talk talk : talks.values()) {
            String id = linkedConferenceId(talk);
            if (id != null) conferenceIds.add(id);
        }
        var conferences = new HashMap<String, Conference>();
        var conferenceNames = new HashMap<String, Optional<String>>();
        for (var document : readDocuments(FirestoreCollections.conferences(collectionPrefix), conferenceIds)) {
            if (document.exists()) {
                conferenceNames.put(document.getId(), readConferenceSearchName(document));
                var conference = ConferenceRepository.readConference(document, logger);
                if (conference != null) conferences.put(document.getId(), conference);
            }
        }
        return talks.entrySet().stream()
                .map(entry -> {
                    Talk talk = entry.getValue();
                    String conferenceId = linkedConferenceId(talk);
                    Talk resolved = conferenceId == null
                            ? talk
                            : talk.withConference(conferences.getOrDefault(
                                    conferenceId,
                                    new Conference(null, talk.conference().name(), null)));
                    String embeddedName =
                            talk.conference() == null ? null : talk.conference().name();
                    String searchName = conferenceNames
                            .getOrDefault(conferenceId, Optional.empty())
                            .orElse(embeddedName);
                    return new SearchDocument(entry.getKey(), talk, resolved, Objects.toString(searchName, ""));
                })
                .toList();
    }

    static String linkedConferenceId(Talk talk) {
        String id = talk.conference() == null ? null : talk.conference().id();
        return isConferenceDocumentId(id) ? id : null;
    }

    static boolean isConferenceDocumentId(String id) {
        return id != null
                && !id.isBlank()
                && !id.contains("/")
                && !id.equals(".")
                && !id.equals("..")
                && id.getBytes(StandardCharsets.UTF_8).length <= MAX_INDEXED_VALUE_BYTES;
    }

    private List<DocumentSnapshot> readDocuments(String collection, Set<String> ids)
            throws ExecutionException, InterruptedException {
        if (ids.isEmpty()) return List.of();
        var refs = ids.stream().map(firestore.collection(collection)::document).toList();
        var documents = new ArrayList<DocumentSnapshot>(refs.size());
        for (int i = 0; i < refs.size(); i += BATCH_SIZE) {
            documents.addAll(firestore
                    .getAll(refs.subList(i, Math.min(i + BATCH_SIZE, refs.size()))
                            .toArray(DocumentReference[]::new))
                    .get());
        }
        return documents;
    }

    record SearchDocument(String id, Talk stored, Talk resolved, String conferenceSearchName) {
        SearchDocument(String id, Talk stored, Talk resolved) {
            this(
                    id,
                    stored,
                    resolved,
                    resolved.conference() == null
                            ? ""
                            : Objects.toString(resolved.conference().name(), ""));
        }
    }

    public TalkFilterOptions findFilterOptions() throws ExecutionException, InterruptedException {
        var cached = filterOptionsCache.getIfPresent(FILTER_OPTIONS_KEY);
        if (cached != null) return cached;

        // Only callers loading options wait here. Searches and invalidations only use optionsLock.
        optionsLoadLock.lockInterruptibly();
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                long generation;
                synchronized (optionsLock) {
                    cached = filterOptionsCache.getIfPresent(FILTER_OPTIONS_KEY);
                    if (cached != null) return cached;
                    generation = filterOptionsCacheGeneration;
                }
                var published = publishFilterOptions(readFilterOptions(), generation);
                if (published != null) return published;
            }
            throw new ThezaurusException(
                    "Les options de filtres sont temporairement indisponibles.", Response.Status.SERVICE_UNAVAILABLE);
        } finally {
            optionsLoadLock.unlock();
        }
    }

    private TalkFilterOptions readFilterOptions() throws ExecutionException, InterruptedException {
        var talks = firestore.collection(getCollectionName()).get().get().getDocuments().stream()
                .map(this::toTalkOrNull)
                .filter(Objects::nonNull)
                .toList();
        return filterOptions(talks);
    }

    private TalkFilterOptions publishFilterOptions(TalkFilterOptions options, long generation) {
        synchronized (optionsLock) {
            var cached = filterOptionsCache.getIfPresent(FILTER_OPTIONS_KEY);
            if (cached != null) return cached;
            if (generation != filterOptionsCacheGeneration) return null;
            filterOptionsCache.put(FILTER_OPTIONS_KEY, options);
            return options;
        }
    }

    static TalkFilterOptions filterOptions(List<Talk> talks) {
        var speakers = talks.stream()
                .map(Talk::speakers)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .filter(speaker -> speaker.name() != null && !speaker.name().isBlank())
                .map(speaker -> new TalkFilterOptions.Speaker(
                        speaker.name().trim(),
                        Objects.toString(speaker.email(), "").trim()))
                .distinct()
                .sorted(java.util.Comparator.comparing(TalkFilterOptions.Speaker::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new TalkFilterOptions(
                speakers,
                sortedOptions(talks.stream().map(Talk::office)),
                sortedOptions(talks.stream().map(Talk::format)),
                sortedOptions(talks.stream().map(Talk::language)),
                sortedOptions(talks.stream()
                        .map(Talk::conference)
                        .filter(Objects::nonNull)
                        .filter(conference ->
                                conference.id() == null || conference.id().isBlank())
                        .map(Conference::name)));
    }

    public void invalidateConferenceSearch(String id) {
        notifySearchChange(new SearchChange(id, true));
    }

    public void invalidateRemovedConferenceSearch(String id) {
        invalidateFilterOptions();
        invalidateConferenceSearch(id);
    }

    private void invalidateTalkSearch(String id) {
        invalidateFilterOptions();
        notifySearchChange(new SearchChange(id, false));
    }

    private void notifySearchChange(SearchChange change) {
        searchChanges.accept(change);
        searchRevision.incrementAndGet();
    }

    void invalidateFilterOptions() {
        synchronized (optionsLock) {
            filterOptionsCache.invalidate(FILTER_OPTIONS_KEY);
            filterOptionsCacheGeneration++;
        }
    }

    private static List<String> sortedOptions(java.util.stream.Stream<String> values) {
        return values.filter(value -> value != null && !value.isBlank())
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    public PagedResult<Talk> findPaged(TalkSearchQuery criteria) throws ExecutionException, InterruptedException {
        var exactFilterValuesByField =
                collectExactFilterValuesByField(criteria.office(), criteria.status(), criteria.filters());
        if (exactFilterValuesByField.values().stream().anyMatch(Set::isEmpty)) {
            return PagedResult.of(List.of(), criteria.page(), criteria.pageSize());
        }
        var candidateQuery = buildCandidateQuery(exactFilterValuesByField, criteria.filters());
        var matchingTalks = readMatchingTalks(candidateQuery, criteria::matchesFilters);
        var preparedTextSearch = TextSearch.prepare(criteria.text());
        if (!preparedTextSearch.isEmpty()) {
            matchingTalks = matchingSearch(matchingTalks, preparedTextSearch);
        }
        return paginateTalks(matchingTalks, criteria.page(), criteria.pageSize());
    }

    private record CandidateQuery(Query query, boolean fullScan, boolean rangeApplied) {}

    private CandidateQuery buildCandidateQuery(
            Map<String, Set<String>> exactFilterValuesByField, TalkFilterQuery filters) {
        Query talksCollection = firestore.collection(getCollectionName());
        var queryWithExactFilters = applyExactFieldFilters(talksCollection, exactFilterValuesByField);
        if (queryWithExactFilters.isPresent()) {
            return new CandidateQuery(queryWithExactFilters.get(), false, false);
        }
        Query queryWithRangeFilter = narrowByRange(talksCollection, filters);
        return new CandidateQuery(
                queryWithRangeFilter, queryWithRangeFilter == talksCollection, queryWithRangeFilter != talksCollection);
    }

    private Optional<Query> applyExactFieldFilters(
            Query firestoreQuery, Map<String, Set<String>> exactFilterValuesByField) {
        int appliedFilterCount = 0;
        int disjunctionCount = 1;
        for (var fieldFilter : exactFilterValuesByField.entrySet().stream()
                .sorted(Comparator.comparingInt(
                        fieldAndValues -> fieldAndValues.getValue().size()))
                .toList()) {
            var allowedValues = List.copyOf(fieldFilter.getValue());
            long expandedDisjunctionCount = (long) disjunctionCount * allowedValues.size();
            if (!fitsFirestoreQueryLimits(allowedValues, expandedDisjunctionCount, appliedFilterCount + 1)) continue;
            firestoreQuery = allowedValues.size() == 1
                    ? firestoreQuery.whereEqualTo(fieldFilter.getKey(), allowedValues.getFirst())
                    : firestoreQuery.whereIn(fieldFilter.getKey(), allowedValues);
            disjunctionCount = (int) expandedDisjunctionCount;
            appliedFilterCount++;
        }
        return appliedFilterCount == 0 ? Optional.empty() : Optional.of(firestoreQuery);
    }

    private boolean fitsFirestoreQueryLimits(List<String> allowedValues, long disjunctionCount, int fieldFilterCount) {
        // Each disjunction contains all delegated field filters.
        return disjunctionCount <= MAX_QUERY_DISJUNCTIONS
                && disjunctionCount * fieldFilterCount <= MAX_QUERY_FILTERS
                && allowedValues.stream()
                        .allMatch(value -> value.getBytes(StandardCharsets.UTF_8).length <= MAX_INDEXED_VALUE_BYTES);
    }

    private List<Talk> readMatchingTalks(CandidateQuery candidateQuery, Predicate<Talk> matchesJavaFilters)
            throws ExecutionException, InterruptedException {
        var cacheGenerationBeforeRead = filterOptionsCacheGenerationToWarm(candidateQuery.fullScan());
        List<Talk> talksForFilterOptions = cacheGenerationBeforeRead.isPresent() ? new ArrayList<>() : List.of();
        List<Talk> matchingTalks = new ArrayList<>();
        for (var document : readCandidateDocuments(candidateQuery)) {
            Talk talk = toTalkOrNull(document);
            if (talk == null) continue;
            if (cacheGenerationBeforeRead.isPresent()) talksForFilterOptions.add(talk);
            if (matchesJavaFilters.test(talk)) matchingTalks.add(talk);
        }
        cacheGenerationBeforeRead.ifPresent(
                generation -> publishFilterOptions(filterOptions(talksForFilterOptions), generation));
        return matchingTalks;
    }

    private List<QueryDocumentSnapshot> readCandidateDocuments(CandidateQuery candidateQuery)
            throws ExecutionException, InterruptedException {
        var documents = candidateQuery.query().get().get().getDocuments();
        if (!candidateQuery.rangeApplied()) return documents;
        // Firestore sorts by the inequality field. Restore document order for Java sort ties.
        return documents.stream()
                .sorted(Comparator.comparing(QueryDocumentSnapshot::getId, TalkRepository::compareDocumentIds))
                .toList();
    }

    static int compareDocumentIds(String first, String second) {
        return Arrays.compareUnsigned(first.getBytes(StandardCharsets.UTF_8), second.getBytes(StandardCharsets.UTF_8));
    }

    private Optional<Long> filterOptionsCacheGenerationToWarm(boolean fullScan) {
        if (!fullScan) return Optional.empty();
        synchronized (optionsLock) {
            return filterOptionsCache.getIfPresent(FILTER_OPTIONS_KEY) == null
                    ? Optional.of(filterOptionsCacheGeneration)
                    : Optional.empty();
        }
    }

    private PagedResult<Talk> paginateTalks(List<Talk> talks, int page, int pageSize)
            throws ExecutionException, InterruptedException {
        talks.sort(this::compareTalks);
        var talkPage = PagedResult.of(talks, page, pageSize);
        return new PagedResult<>(
                resolveConferences(talkPage.items()),
                talkPage.total(),
                talkPage.page(),
                talkPage.pageSize(),
                talkPage.totalPages());
    }

    private Map<String, Set<String>> collectExactFilterValuesByField(
            String office, TalkStatus status, TalkFilterQuery filters) {
        Map<String, Set<String>> exactFilterValuesByField = new LinkedHashMap<>();
        if (office != null && !office.isBlank()) {
            exactFilterValuesByField.put("office", new LinkedHashSet<>(List.of(office)));
        }
        if (status != null && status != TalkStatus.PLANNED) {
            exactFilterValuesByField.put("status", new LinkedHashSet<>(List.of(status.name())));
        }
        filters.criteria().stream()
                .filter(criterion -> "oneOf".equals(criterion.operator()))
                .forEach(criterion -> addExactFieldFilter(exactFilterValuesByField, criterion));
        return exactFilterValuesByField;
    }

    private void addExactFieldFilter(Map<String, Set<String>> exactFilterValuesByField, TalkFilter criterion) {
        var values = criterion.values();
        var field = criterion.field();
        switch (field) {
            case "status" -> {
                if (!values.contains(TalkStatus.PLANNED.name()))
                    intersectFilterValues(exactFilterValuesByField, field, values);
            }
            case "visibility" -> {
                if (!values.contains(Visibility.PRIVATE.name()))
                    intersectFilterValues(exactFilterValuesByField, field, values);
            }
            case "conferenceStatus" ->
                intersectFilterValues(exactFilterValuesByField, "status", statusesForConferenceOutcomes(values));
            case "conference" -> addConferenceFieldFilter(exactFilterValuesByField, criterion.conferenceReferences());
            default -> {
                if (EXACT_QUERY_FIELDS.contains(field)) intersectFilterValues(exactFilterValuesByField, field, values);
            }
        }
    }

    private List<String> statusesForConferenceOutcomes(List<String> outcomes) {
        return Arrays.stream(TalkStatus.values())
                .map(TalkStatus::name)
                .filter(name -> {
                    var outcome = ConferenceTalkStatus.fromTalkStatus(name);
                    return outcome != null && outcomes.contains(outcome.name());
                })
                .toList();
    }

    private void addConferenceFieldFilter(
            Map<String, Set<String>> exactFilterValuesByField, List<TalkFilter.ConferenceReference> references) {
        var kind = references.getFirst().kind();
        if (references.stream().allMatch(reference -> reference.kind() == kind)) {
            String field =
                    switch (kind) {
                        case ID -> "conference.id";
                        case NAME -> "conference.name";
                    };
            intersectFilterValues(
                    exactFilterValuesByField,
                    field,
                    references.stream()
                            .map(TalkFilter.ConferenceReference::value)
                            .toList());
        }
    }

    private void intersectFilterValues(
            Map<String, Set<String>> exactFilterValuesByField, String field, List<String> values) {
        exactFilterValuesByField.merge(field, new LinkedHashSet<>(values), (previous, next) -> {
            previous.retainAll(next);
            return previous;
        });
    }

    private Query narrowByRange(Query query, TalkFilterQuery filters) {
        // A single inequality field can use its automatic index.
        var audienceCriterion = filters.criteria().stream()
                .filter(criterion -> "audience".equals(criterion.field()) && !"missing".equals(criterion.operator()))
                .findFirst();
        return audienceCriterion
                .map(criterion -> applyAudienceRange(query, criterion))
                .orElseGet(() -> applyTextPresence(query, filters));
    }

    private Query applyTextPresence(Query query, TalkFilterQuery filters) {
        return filters.criteria().stream()
                .filter(criterion -> "present".equals(criterion.operator()))
                .map(TalkFilter::field)
                .filter(TEXT_PRESENCE_QUERY_FIELDS::contains)
                // Whitespace-only strings also pass this query and are rejected in Java.
                .findFirst()
                .map(field -> query.whereGreaterThan(field, ""))
                .orElse(query);
    }

    private Query applyAudienceRange(Query query, TalkFilter criterion) {
        if ("present".equals(criterion.operator())) {
            return query.whereGreaterThanOrEqualTo("audience", Integer.MIN_VALUE);
        }
        int firstAudienceValue = Integer.parseInt(criterion.values().getFirst());
        if ("atMost".equals(criterion.operator())) {
            return query.whereLessThan("audience", firstAudienceValue + 1L);
        }
        // Historical Firestore doubles are truncated towards zero by the integer mapper.
        var queryWithLowerAudienceBound = firstAudienceValue == 0
                ? query.whereGreaterThan("audience", -1)
                : query.whereGreaterThanOrEqualTo("audience", firstAudienceValue);
        if ("atLeast".equals(criterion.operator())) return queryWithLowerAudienceBound;
        return queryWithLowerAudienceBound.whereLessThan(
                "audience", Integer.parseInt(criterion.values().getLast()) + 1L);
    }

    private List<Talk> matchingSearch(List<Talk> talks, TextSearch.Query search)
            throws ExecutionException, InterruptedException {
        List<Talk> matches = new ArrayList<>();
        List<TalkSearchText> awaitingConference = new ArrayList<>();
        for (Talk talk : talks) {
            var searchable = new TalkSearchText(talk);
            if (searchable.matchesDirectly(search)) {
                matches.add(talk);
            } else if (searchable.hasLinkedConference()) {
                awaitingConference.add(searchable);
            }
        }
        if (awaitingConference.isEmpty()) return matches;

        List<String> conferenceIds = awaitingConference.stream()
                .map(candidate -> candidate.talk().conference().id())
                .distinct()
                .toList();
        Map<String, Optional<String>> names = getConferenceSearchNames(conferenceIds);
        for (var candidate : awaitingConference) {
            Talk talk = candidate.talk();
            String name =
                    names.get(talk.conference().id()).orElse(talk.conference().name());
            if (candidate.matches(search, name)) {
                matches.add(talk);
            }
        }
        return matches;
    }

    private Map<String, Optional<String>> getConferenceSearchNames(List<String> ids)
            throws ExecutionException, InterruptedException {
        var names = new HashMap<String, Optional<String>>();
        var conferences = firestore.collection(FirestoreCollections.conferences(collectionPrefix));
        for (int offset = 0; offset < ids.size(); offset += BATCH_SIZE) {
            var batch = ids.subList(offset, Math.min(offset + BATCH_SIZE, ids.size()));
            var references = batch.stream().map(conferences::document).toArray(DocumentReference[]::new);
            batch.forEach(id -> names.put(id, Optional.empty()));
            for (var document :
                    firestore.getAll(references, FieldMask.of("name")).get()) {
                if (document.exists()) {
                    names.put(document.getId(), readConferenceSearchName(document));
                }
            }
        }
        return names;
    }

    private Optional<String> readConferenceSearchName(DocumentSnapshot document) {
        try {
            return Optional.ofNullable(document.getString("name")).filter(name -> !name.isBlank());
        } catch (ClassCastException failure) {
            logger.warnv(failure, "Nom de conférence {0} illisible", document.getId());
            return Optional.empty();
        }
    }

    int compareTalks(Talk firstTalk, Talk secondTalk) {
        String firstTalkDate = normalizeDate(firstTalk != null ? firstTalk.date() : null);
        String secondTalkDate = normalizeDate(secondTalk != null ? secondTalk.date() : null);

        int dateComparison = compareDatesDescNullsLast(firstTalkDate, secondTalkDate);
        if (dateComparison != 0) {
            return dateComparison;
        }

        String title1 = firstTalk != null && firstTalk.title() != null ? firstTalk.title() : "";
        String title2 = secondTalk != null && secondTalk.title() != null ? secondTalk.title() : "";
        return String.CASE_INSENSITIVE_ORDER.compare(title1, title2);
    }

    private String normalizeDate(String date) {
        return (date == null || date.isBlank()) ? null : date.trim();
    }

    private int compareDatesDescNullsLast(String firstDate, String secondDate) {
        if (firstDate == null && secondDate == null) return 0;
        if (firstDate == null) return 1;
        if (secondDate == null) return -1;
        return secondDate.compareTo(firstDate);
    }

    private List<Talk> resolveConferences(List<Talk> talks) throws ExecutionException, InterruptedException {
        if (talks == null || talks.isEmpty()) {
            return Collections.emptyList();
        }
        List<Talk> result = new ArrayList<>(talks.size());
        Map<String, Conference> cache = new HashMap<>();
        for (Talk talk : talks) {
            result.add(resolveConference(talk, cache));
        }
        return Collections.unmodifiableList(result);
    }

    public Talk findById(String id) throws ExecutionException, InterruptedException {
        DocumentReference docRef = firestore.collection(getCollectionName()).document(id);
        ApiFuture<DocumentSnapshot> future = docRef.get();
        DocumentSnapshot document = future.get();
        if (!document.exists()) {
            return null;
        }
        return resolveConference(toTalkOrNull(document), new HashMap<>());
    }

    private Conference readLinkedConference(DocumentSnapshot document) throws ExecutionException, InterruptedException {
        return ConferenceRepository.readConference(document, logger);
    }

    private Talk resolveConference(Talk talk, Map<String, Conference> cache)
            throws ExecutionException, InterruptedException {
        if (talk == null) return null;
        String id = linkedConferenceId(talk);
        if (id == null) return talk;
        if (!cache.containsKey(id)) {
            String collection = FirestoreCollections.conferences(collectionPrefix);
            DocumentSnapshot document =
                    firestore.collection(collection).document(id).get().get();
            cache.put(id, document.exists() ? readLinkedConference(document) : null);
        }
        Conference conference = cache.get(id);
        return talk.withConference(
                conference != null
                        ? conference
                        : new Conference(null, talk.conference().name(), null));
    }

    /** Read only preview labels, with a stable document-ID cursor and bounded Firestore reads. */
    public TemplateContextPage findContextOptions(String cursor) throws ExecutionException, InterruptedException {
        int pageSize = 50;
        Query query = firestore
                .collection(getCollectionName())
                .select("title", "date")
                .orderBy(FieldPath.documentId())
                .limit(pageSize + 1);
        if (cursor != null) query = query.startAfter(cursor);
        var documents = query.get().get().getDocuments();
        var options = documents.stream()
                .limit(pageSize)
                .map(document -> {
                    Object title = document.get("title");
                    Object date = document.get("date");
                    String label = title instanceof String value && !value.isBlank() ? value : document.getId();
                    if (date instanceof String value && !value.isBlank()) label += " — " + value;
                    return new TemplateContextOption(document.getId(), label);
                })
                .toList();
        return new TemplateContextPage(
                options,
                documents.size() > pageSize ? documents.get(pageSize - 1).getId() : null);
    }

    /**
     * Tente de désérialiser le document en {@link Talk}. Si le document est corrompu ou
     * comporte des données imbriquées invalides, il est ignoré pour éviter de bloquer la liste.
     */
    private Talk toTalkOrNull(DocumentSnapshot doc) {
        try {
            Talk talk = doc.toObject(Talk.class);
            if (talk != null && (talk.id() == null || talk.id().isBlank())) {
                talk = talk.withId(doc.getId());
            }
            return talk;
        } catch (RuntimeException e) {
            logger.errorv(e, "Talk {0} illisible, document ignoré", doc.getId());
            return null;
        }
    }

    @Inject
    TalkFormatRepository formats;

    public Talk create(Talk talk) throws ExecutionException, InterruptedException {
        talk = talk.withFeedbackReminderSent(false);
        if (talk.id() == null || talk.id().isEmpty()) {
            talk = talk.withId(UUID.randomUUID().toString());
        }
        Talk saved = save(talk, null);
        invalidateTalkSearch(saved.id());
        return saved;
    }

    public Talk update(String id, Talk talk, java.util.function.Predicate<Talk> canEdit)
            throws ExecutionException, InterruptedException {
        Talk saved = save(talk.withId(id), canEdit);
        invalidateTalkSearch(id);
        return saved;
    }

    private Talk save(Talk talk, java.util.function.Predicate<Talk> canEdit)
            throws ExecutionException, InterruptedException {
        DocumentReference reference = firestore.collection(getCollectionName()).document(talk.id());
        return FirestoreTransactions.run(firestore, transaction -> {
            Boolean reminderSent = talk.feedbackReminderSent();
            DocumentSnapshot stored = null;
            if (canEdit != null) {
                stored = transaction.get(reference).get();
                if (!stored.exists()) throw new WebApplicationException("Talk introuvable", 404);
                if (!canEdit.test(stored.toObject(Talk.class)))
                    throw new WebApplicationException("Modification non autorisée", 403);
                reminderSent = Boolean.TRUE.equals(stored.getBoolean("feedbackReminderSent"));
            }
            Conference selected = talk.conference();
            Map<String, String> storedConference = null;
            Conference current = selected;
            String newId = selected != null ? selected.id() : null;
            if (newId != null && newId.isBlank()) newId = null;
            String oldId = stored != null ? ConferenceCounters.conferenceId(stored) : null;
            Map<String, DocumentSnapshot> conferenceDocuments = new HashMap<>();
            if (newId != null) {
                if (!isConferenceDocumentId(newId)) {
                    throw new WebApplicationException(
                            "Identifiant de conférence invalide. Sélectionnez une conférence ou saisissez un nom libre.",
                            400);
                }
                DocumentReference conferenceReference = firestore
                        .collection(FirestoreCollections.conferences(collectionPrefix))
                        .document(newId);
                DocumentSnapshot conference =
                        transaction.get(conferenceReference).get();
                if (!conference.exists() || Boolean.TRUE.equals(conference.getBoolean("deleting"))) {
                    throw new WebApplicationException(
                            "La conférence n’est plus disponible. Sélectionnez une autre conférence ou saisissez un nom libre.",
                            409);
                }
                current = conference.toObject(Conference.class);
                storedConference = Map.of("id", newId);
                conferenceDocuments.put(newId, conference);
            } else if (selected != null
                    && selected.name() != null
                    && !selected.name().isBlank()) {
                storedConference = Map.of("name", selected.name().trim());
                current = new Conference(null, selected.name().trim(), null);
            }
            boolean unchangedFormat = stored != null
                    && Objects.equals(oldId, newId)
                    && (newId != null
                            || Objects.equals(
                                    stored.get("conference.name"),
                                    storedConference == null ? null : storedConference.get("name")))
                    && Objects.equals(stored.getString("format"), talk.format());
            boolean newDraftWithoutFormat = stored == null
                    && talk.status() == TalkStatus.DRAFT
                    && (talk.format() == null || talk.format().isBlank());
            if (!unchangedFormat && !newDraftWithoutFormat) {
                var selection = newId == null ? List.<String>of() : current.acceptedFormatIds();
                boolean allowed = TalkFormatRepository.eligible(formats.read(transaction), selection).stream()
                        .anyMatch(format -> format.id().equals(talk.format()));
                if (!allowed) {
                    throw new WebApplicationException(
                            "Choisissez un format de talk disponible pour cette conférence.", 400);
                }
            }
            if (oldId != null && !oldId.equals(newId)) {
                DocumentReference oldReference = firestore
                        .collection(FirestoreCollections.conferences(collectionPrefix))
                        .document(oldId);
                DocumentSnapshot oldConference = transaction.get(oldReference).get();
                // Never recreate a conference that has already been deleted.
                if (oldConference.exists()) {
                    conferenceDocuments.put(oldId, oldConference);
                }
            }
            Map<String, ConferenceCounters.Counts> deltas = new HashMap<>();
            if (oldId != null)
                deltas.put(oldId, ConferenceCounters.ZERO.minus(ConferenceCounters.storedContribution(stored)));
            if (newId != null)
                deltas.merge(newId, ConferenceCounters.contribution(talk.status()), ConferenceCounters.Counts::plus);
            List<ConferenceCounters.Update> updates = new ArrayList<>();
            for (var entry : conferenceDocuments.entrySet()) {
                var prepared = ConferenceCounters.applyDelta(
                        transaction,
                        entry.getValue(),
                        firestore.collection(getCollectionName()),
                        entry.getKey(),
                        deltas.getOrDefault(entry.getKey(), ConferenceCounters.ZERO));
                if (prepared.isPresent()) {
                    var update = prepared.get();
                    updates.add(update);
                    if (current != null && entry.getKey().equals(newId)) {
                        current = update.counts().applyTo(current.id(), current);
                    }
                }
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = new HashMap<>((Map<String, Object>) CustomClassMapper.serialize(talk));
            payload.put("conference", storedConference);
            payload.put("feedbackReminderSent", reminderSent);
            // Slack historically placed the presentation date inside the embedded conference.
            if ((talk.date() == null || talk.date().isBlank())
                    && selected != null
                    && selected.id() == null
                    && selected.date() != null
                    && selected.date().getStart() != null) {
                payload.put("date", selected.date().getStart());
            }
            for (var update : updates) update.write(transaction);
            if (canEdit == null) transaction.create(reference, payload);
            else transaction.set(reference, payload);
            return talk.withConference(current)
                    .withDate((String) payload.get("date"))
                    .withFeedbackReminderSent(Boolean.TRUE.equals(reminderSent));
        });
    }

    public void delete(String id) throws ExecutionException, InterruptedException {
        DocumentReference reference = firestore.collection(getCollectionName()).document(id);
        FirestoreTransactions.run(firestore, transaction -> {
            DocumentSnapshot stored = transaction.get(reference).get();
            if (!stored.exists()) return null;
            String conferenceId = ConferenceCounters.conferenceId(stored);
            Optional<ConferenceCounters.Update> update = Optional.empty();
            if (conferenceId != null) {
                DocumentReference conferenceReference = firestore
                        .collection(FirestoreCollections.conferences(collectionPrefix))
                        .document(conferenceId);
                DocumentSnapshot conference =
                        transaction.get(conferenceReference).get();
                update = ConferenceCounters.applyDelta(
                        transaction,
                        conference,
                        firestore.collection(getCollectionName()),
                        conferenceId,
                        ConferenceCounters.ZERO.minus(ConferenceCounters.storedContribution(stored)));
            }
            update.ifPresent(value -> value.write(transaction));
            transaction.delete(reference);
            return null;
        });
        invalidateTalkSearch(id);
    }

    /** Réduit les copies embarquées, sans rapprochement par nom ni perte de la date Slack. */
    public int migrateLegacyConferences() throws ExecutionException, InterruptedException {
        int migrated = 0;
        for (DocumentSnapshot document :
                firestore.collection(getCollectionName()).get().get().getDocuments()) {
            if (!(document.get("conference") instanceof Map<?, ?> legacy) || legacy.size() <= 1) continue;
            boolean changed = FirestoreTransactions.run(firestore, transaction -> {
                DocumentSnapshot current =
                        transaction.get(document.getReference()).get();
                if (!current.exists()
                        || !(current.get("conference") instanceof Map<?, ?> embedded)
                        || embedded.size() <= 1) return false;
                Map<String, Object> updates = new HashMap<>();
                Object reference = embedded.get("id");
                Map<String, String> conference = null;
                if (reference instanceof String id && isConferenceDocumentId(id)) {
                    DocumentSnapshot target = transaction
                            .get(firestore
                                    .collection(FirestoreCollections.conferences(collectionPrefix))
                                    .document(id))
                            .get();
                    // Keep existing attachments visible to the deletion worker, which detaches
                    // talks and decrements counters atomically. This is not a new attachment.
                    if (target.exists()) conference = Map.of("id", id);
                }
                if (conference == null && embedded.get("name") instanceof String name && !name.isBlank()) {
                    conference = Map.of("name", name.trim());
                }
                updates.put("conference", conference);
                String date = current.getString("date");
                if (date == null || date.isBlank()) {
                    Object legacyDate = embedded.get("date");
                    if (legacyDate instanceof Map<?, ?> period && period.get("start") instanceof String start)
                        updates.put("date", start);
                    else if (legacyDate instanceof String start && !start.isBlank()) updates.put("date", start);
                }
                transaction.update(document.getReference(), updates);
                return true;
            });
            if (changed) migrated++;
        }
        return migrated;
    }

    public void markFeedbackReminderSent(String id) throws ExecutionException, InterruptedException {
        firestore
                .collection(getCollectionName())
                .document(id)
                .update("feedbackReminderSent", true)
                .get();
    }

    public List<Talk> findFeedbackReminderCandidates(LocalDate today) throws ExecutionException, InterruptedException {
        Query query = firestore
                .collection(getCollectionName())
                .whereEqualTo("feedbackReminderSent", false)
                .whereEqualTo("visibility", Visibility.PUBLIC.name())
                .whereIn("status", List.of(TalkStatus.ACCEPTED.name(), TalkStatus.DONE.name()))
                .whereLessThan("date", today.toString());
        QuerySnapshot querySnapshot = query.get().get();
        return querySnapshot.getDocuments().stream()
                .map(this::toTalkOrNull)
                .filter(Objects::nonNull)
                .toList();
    }

    public int migrateFeedbackReminderSent() throws ExecutionException, InterruptedException {
        QuerySnapshot snapshot = firestore.collection(getCollectionName()).get().get();
        int migrated = 0;
        WriteBatch batch = firestore.batch();
        int pending = 0;
        for (QueryDocumentSnapshot doc : snapshot.getDocuments()) {
            if (doc.contains("feedbackReminderSent") && doc.get("feedbackReminderSent") != null) {
                continue;
            }
            batch.update(doc.getReference(), "feedbackReminderSent", false);
            migrated++;
            if (++pending == BATCH_SIZE) {
                batch.commit().get();
                batch = firestore.batch();
                pending = 0;
            }
        }
        if (pending > 0) {
            batch.commit().get();
        }
        return migrated;
    }
}
