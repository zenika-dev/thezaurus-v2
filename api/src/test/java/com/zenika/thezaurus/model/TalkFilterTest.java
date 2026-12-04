package com.zenika.thezaurus.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class TalkFilterTest {
    private final Talk talk = new Talk(
            "talk",
            "Sécurité Java",
            "Résumé",
            List.of(User.builder().name("Élodie").build()),
            "paris",
            new Conference("devfest", "DevFest", null),
            TalkStatus.DONE,
            Visibility.PUBLIC,
            "Atelier ",
            "2026-05-15",
            null,
            "Notes",
            null,
            "",
            0,
            false);

    @ParameterizedTest
    @MethodSource("comparisons")
    void evaluatesOperators(String field, String operator, List<String> values, boolean expected) {
        var predicate = new TalkFilter(field, operator, values).predicate();
        if (expected) assertTrue(predicate.test(talk));
        else assertFalse(predicate.test(talk));
    }

    @Test
    void matchesSpeakerNameWhenEmailIsPresent() {
        var withEmail = talk.withSpeakers(List.of(
                User.builder().name("Élodie").email("elodie@example.com").build()));
        assertTrue(new TalkFilter("speakers", "oneOf", List.of("name:elodie"))
                .predicate()
                .test(withEmail));
        assertFalse(new TalkFilter("speakers", "oneOf", List.of("email:other@example.com"))
                .predicate()
                .test(withEmail));
    }

    static Stream<Arguments> comparisons() {
        return Stream.of(
                Arguments.of("title", "contains", List.of("securite"), true),
                Arguments.of("description", "contains", List.of("Java"), false),
                Arguments.of("format", "oneOf", List.of("Conférence", "Atelier "), true),
                Arguments.of("format", "oneOf", List.of("Atelier"), false),
                Arguments.of("speakers", "oneOf", List.of("name:elodie"), true),
                Arguments.of("speakers", "oneOf", List.of("email:elodie@example.com"), false),
                Arguments.of("status", "oneOf", List.of("DONE"), true),
                Arguments.of("conferenceStatus", "oneOf", List.of("ACCEPTED"), true),
                Arguments.of("conferenceStatus", "oneOf", List.of("REJECTED"), false),
                Arguments.of("date", "equals", List.of("2026-05-15"), true),
                Arguments.of("date", "before", List.of("2026-05-15"), false),
                Arguments.of("date", "before", List.of("2026-05-16"), true),
                Arguments.of("date", "after", List.of("2026-05-15"), false),
                Arguments.of("date", "after", List.of("2026-05-14"), true),
                Arguments.of("date", "between", List.of("2026-05-15", "2026-05-16"), true),
                Arguments.of("date", "between", List.of("2026-05-14", "2026-05-15"), true),
                Arguments.of("audience", "atLeast", List.of("0"), true),
                Arguments.of("audience", "atLeast", List.of("1"), false),
                Arguments.of("audience", "atMost", List.of("0"), true),
                Arguments.of("audience", "between", List.of("0", "10"), true),
                Arguments.of("audience", "present", List.of(), true),
                Arguments.of("audience", "missing", List.of(), false),
                Arguments.of("replay", "missing", List.of(), true),
                Arguments.of("replay", "present", List.of(), false),
                Arguments.of("notes", "present", List.of(), true),
                Arguments.of("slides", "contains", List.of("example"), false));
    }

    @ParameterizedTest
    @MethodSource("invalidFilters")
    void rejectsInvalidCriteria(TalkFilter filter) {
        assertThrows(IllegalArgumentException.class, filter::predicate);
    }

    static Stream<TalkFilter> invalidFilters() {
        return Stream.of(
                new TalkFilter(null, "contains", List.of("Java")),
                new TalkFilter("title", null, List.of("Java")),
                new TalkFilter("title", "contains", null),
                new TalkFilter("title", "contains", Arrays.asList((String) null)),
                new TalkFilter("title", "contains", List.of(" ")),
                new TalkFilter("unknown", "contains", List.of("Java")),
                new TalkFilter("title", "contains", List.of()),
                new TalkFilter("title", "contains", List.of("Java", "Kotlin")),
                new TalkFilter("title", "missing", List.of()),
                new TalkFilter("notes", "present", List.of("Java")),
                new TalkFilter("notes", "unknown", List.of()),
                new TalkFilter("format", "oneOf", List.of()),
                new TalkFilter("status", "contains", List.of("DONE")),
                new TalkFilter("speakers", "oneOf", List.of("unknown")),
                new TalkFilter("speakers", "oneOf", List.of("name:")),
                new TalkFilter("speakers", "oneOf", List.of("email:")),
                new TalkFilter("speakers", "present", List.of()),
                new TalkFilter("date", "equals", List.of("2026-02-30")),
                new TalkFilter("date", "between", List.of("2026-05-16", "2026-05-15")),
                new TalkFilter("date", "between", List.of("2026-05-15")),
                new TalkFilter("date", "atLeast", List.of("2026-05-15")),
                new TalkFilter("audience", "equals", List.of("-1")),
                new TalkFilter("audience", "equals", List.of("2147483648")),
                new TalkFilter("audience", "equals", List.of("1.5")),
                new TalkFilter("audience", "before", List.of("1")));
    }

    @Test
    void pendingConferenceFilterExcludesOtherSubmissionOutcomes() {
        var pending = new TalkFilter("conferenceStatus", "oneOf", List.of("SUBMITTED")).predicate();
        for (TalkStatus status :
                List.of(TalkStatus.SUBMITTED, TalkStatus.ACCEPTED, TalkStatus.REJECTED, TalkStatus.DONE)) {
            var candidate = new Talk(
                    talk.id(),
                    talk.title(),
                    talk.description(),
                    talk.speakers(),
                    talk.office(),
                    talk.conference(),
                    status,
                    talk.visibility(),
                    talk.format(),
                    talk.date(),
                    talk.language(),
                    talk.notes(),
                    talk.slides(),
                    talk.replay(),
                    talk.audience(),
                    false);
            if (status == TalkStatus.SUBMITTED) assertTrue(pending.test(candidate));
            else assertFalse(pending.test(candidate));
        }
    }

    @Test
    void filtersAnExactFreeConferenceNameAndLegacyDefaults() {
        var legacy = new Talk("legacy", "Talk", "Résumé").withConference(new Conference(null, "DevFest", null));
        var titleOnly = new Talk("title", "DevFest", "Résumé");
        var conference = new TalkFilter("conference", "oneOf", List.of("name:DevFest")).predicate();
        assertTrue(conference.test(legacy));
        assertFalse(conference.test(titleOnly));
        assertFalse(conference.test(talk));
        assertTrue(new TalkFilter("status", "oneOf", List.of("PLANNED"))
                .predicate()
                .test(legacy));
        assertTrue(new TalkFilter("visibility", "oneOf", List.of("PRIVATE"))
                .predicate()
                .test(legacy));
    }
}
