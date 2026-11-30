package com.zenika.thezaurus.repository;

import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.model.Visibility;
import com.zenika.thezaurus.util.TextSearch;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.util.BytesRef;

final class TalkSearchFields {
    private static final List<String> CHOICES =
            List.of("conferenceStatus", "office", "format", "language", "status", "visibility");
    private static final List<String> TEXT = List.of("title", "description", "notes", "slides", "replay");
    private static final List<String> PRESENCE = List.of("notes", "slides", "replay", "language", "audience", "date");
    private static final HexFormat HEX = HexFormat.of();
    private static final int MAX_SORT_BYTES = 32766;

    static final String ID = "id";
    static final String ID_SORT = "idSort";
    static final String DATE_SORT = "dateSort";
    static final String TITLE_SORT = "titleSort";

    static Document document(TalkRepository.SearchDocument source) {
        Talk talk = source.stored();
        var document = new Document();
        document.add(new StringField(ID, source.id(), Field.Store.YES));
        addSortKey(document, ID_SORT, "x" + HEX.formatHex(source.id().getBytes(StandardCharsets.UTF_8)));
        addSortKey(document, TITLE_SORT, boundedSortKey(titleSort(talk.title())));
        String date = talk.date();
        addSortKey(
                document,
                DATE_SORT,
                boundedSortKey(date == null || date.isBlank() ? "0" : "1" + sortValueToken(date.trim())));
        Long epochDay = date(date);
        document.add(new LongPoint("date", epochDay == null ? Long.MIN_VALUE : epochDay));
        document.add(new LongPoint("audience", Objects.requireNonNullElse(talk.audience(), -1)));
        addTerm(document, "office", exactValueToken(talk.office()));
        addTerm(document, "format", exactValueToken(talk.format()));
        addTerm(document, "language", exactValueToken(talk.language()));
        addTerm(
                document,
                "status",
                exactValueToken(Objects.requireNonNullElse(talk.status(), TalkStatus.PLANNED)
                        .name()));
        addTerm(
                document,
                "visibility",
                exactValueToken(Objects.requireNonNullElse(talk.visibility(), Visibility.PRIVATE)
                        .name()));
        var conference = talk.conference();
        String conferenceKey = null;
        if (conference != null) {
            if (hasText(conference.getId())) conferenceKey = "ID:" + conference.getId();
            else if (hasText(conference.getName())) conferenceKey = "NAME:" + conference.getName();
        }
        addTerm(document, "conference", exactValueToken(conferenceKey));
        addTerm(document, "conferenceStatus", exactValueToken(TalkFilter.conferenceStatus(talk)));
        addPresence(document, "date", epochDay != null);
        addPresence(document, "audience", talk.audience() != null);
        addPresence(document, "language", hasText(talk.language()));
        addPresence(document, "notes", hasText(talk.notes()));
        addPresence(document, "slides", hasText(talk.slides()));
        addPresence(document, "replay", hasText(talk.replay()));
        indexFragments(document, "title", talk.title());
        indexFragments(document, "description", talk.description());
        indexFragments(document, "notes", talk.notes());
        indexFragments(document, "slides", talk.slides());
        indexFragments(document, "replay", talk.replay());
        indexFragments(
                document,
                "global",
                String.join(
                        " ",
                        Objects.toString(talk.title(), ""),
                        Objects.toString(talk.description(), ""),
                        TalkSearchText.speakers(talk),
                        conferenceName(source)));
        return document;
    }

    private static void addSortKey(Document document, String field, String value) {
        document.add(new SortedDocValuesField(field, new BytesRef(value)));
    }

    private static void addTerm(Document document, String field, String value) {
        document.add(new StringField(field, value, Field.Store.NO));
    }

    private static void addPresence(Document document, String field, boolean present) {
        addTerm(document, field + "Present", Boolean.toString(present));
    }

    private static void indexFragments(Document document, String field, String value) {
        String gramsField = field + "Grams";
        for (String fragment : fragments(value)) {
            addTerm(document, gramsField, fragment);
        }
    }

    static boolean needsExactSort(Talk talk) {
        // Encoded sort keys are ASCII. Allow the full comparator to break any truncated-key ties.
        return (talk.title() != null
                        && talk.title().codePointCount(0, talk.title().length()) * 8L + 1 > MAX_SORT_BYTES)
                || (talk.date() != null
                        && !talk.date().isBlank()
                        && talk.date().trim().length() * 4L + 2 > MAX_SORT_BYTES);
    }

    private static String boundedSortKey(String key) {
        return key.substring(0, Math.min(key.length(), MAX_SORT_BYTES));
    }

    static Plan plan(TalkSearchQuery criteria, TextSearch.Query text) {
        var clauses = new LinkedHashSet<Clause>();
        if (criteria.status() != null) {
            clauses.add(new Terms(
                    "status", List.of(exactValueToken(criteria.status().name()))));
        }
        if (hasText(criteria.office())) {
            clauses.add(new Terms("office", List.of(exactValueToken(criteria.office()))));
        }
        boolean verify =
                hasText(criteria.speakerEmail()) || !text.isEmpty() || needsExactVerification(criteria.office());
        for (var filter : criteria.filters().criteria()) {
            List<Clause> structured = structured(filter);
            if (!structured.isEmpty()) {
                clauses.addAll(structured);
                verify |= "conference".equals(filter.field())
                        || CHOICES.contains(filter.field())
                                && "oneOf".equals(filter.operator())
                                && filter.values().stream().anyMatch(TalkSearchFields::needsExactVerification);
            } else {
                verify = true;
                if ("contains".equals(filter.operator()) && TEXT.contains(filter.field())) {
                    addGrams(
                            clauses,
                            filter.field(),
                            TextSearch.normalize(filter.values().getFirst().trim()),
                            12);
                }
            }
        }
        for (String word : text.terms()) {
            addGrams(clauses, "global", word, 4);
        }
        return new Plan(List.copyOf(clauses), verify);
    }

    private static List<Clause> structured(TalkFilter filter) {
        String field = filter.field();
        if ("conference".equals(field) && "oneOf".equals(filter.operator())) {
            return List.of(new Terms(
                    field,
                    filter.conferenceReferences().stream()
                            .map(reference -> exactValueToken(reference.kind() + ":" + reference.value()))
                            .toList()));
        }
        if (CHOICES.contains(field) && "oneOf".equals(filter.operator())) {
            return List.of(new Terms(
                    field,
                    filter.values().stream()
                            .map(TalkSearchFields::exactValueToken)
                            .toList()));
        }
        if (PRESENCE.contains(field) && ("present".equals(filter.operator()) || "missing".equals(filter.operator()))) {
            return List.of(
                    new Terms(field + "Present", List.of(Boolean.toString("present".equals(filter.operator())))));
        }
        if ("date".equals(field) || "audience".equals(field)) {
            var values = filter.values().stream()
                    .map(value -> "date".equals(field) ? LocalDate.parse(value).toEpochDay() : Long.parseLong(value))
                    .toList();
            long first = values.getFirst();
            var range =
                    switch (filter.operator()) {
                        case "equals" -> new Range(field, first, first);
                        case "before" -> new Range(field, null, first - 1);
                        case "after" -> new Range(field, first + 1, null);
                        case "atLeast" -> new Range(field, first, null);
                        case "atMost" -> new Range(field, null, first);
                        case "between" -> new Range(field, first, values.getLast());
                        default -> throw new IllegalArgumentException("Filtre numérique invalide");
                    };
            return List.of(new Terms(field + "Present", List.of("true")), range);
        }
        return List.of();
    }

    static String conferenceName(TalkRepository.SearchDocument source) {
        return source.conferenceSearchName();
    }

    private static String titleSort(String value) {
        var result = new StringBuilder("x");
        Objects.toString(value, "")
                .codePoints()
                .forEach(code -> result.append(HEX.toHexDigits(Character.toLowerCase(Character.toUpperCase(code)))));
        return result.toString();
    }

    // The prefix keeps a missing value distinct from every stored string.
    private static boolean needsExactVerification(String value) {
        return value != null && value.length() * 4L + 1 > MAX_SORT_BYTES;
    }

    private static String exactValueToken(String value) {
        return needsExactVerification(value) ? "long" : sortValueToken(value);
    }

    private static String sortValueToken(String value) {
        if (value == null) {
            return "n";
        }
        var result = new StringBuilder("x");
        for (int i = 0; i < value.length(); i++) {
            result.append(HEX.toHexDigits(value.charAt(i)));
        }
        return result.toString();
    }

    private static List<String> fragments(String value) {
        String normalized = TextSearch.normalize(value);
        var keys = new LinkedHashSet<String>();
        for (int size = 1; size <= 3; size++) {
            keys.addAll(distinctFragments(normalized, size, Integer.MAX_VALUE));
        }
        return List.copyOf(keys);
    }

    private static void addGrams(LinkedHashSet<Clause> clauses, String field, String value, int limit) {
        if (!value.isEmpty()) {
            distinctFragments(value, Math.min(3, value.length()), limit)
                    .forEach(gram -> clauses.add(new Terms(field + "Grams", List.of(gram))));
        }
    }

    private static LinkedHashSet<String> distinctFragments(String text, int size, int limit) {
        var result = new LinkedHashSet<String>();
        for (int i = 0; i + size <= text.length() && result.size() < limit; i++) {
            result.add(text.substring(i, i + size));
        }
        return result;
    }

    private static Long date(String value) {
        try {
            return value == null ? null : LocalDate.parse(value).toEpochDay();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    sealed interface Clause permits Terms, Range {}

    record Terms(String field, List<String> values) implements Clause {}

    record Range(String field, Long lower, Long upper) implements Clause {}

    record Plan(List<Clause> clauses, boolean verify) {}

    private TalkSearchFields() {}
}
