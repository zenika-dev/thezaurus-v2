package com.zenika.thezaurus.model;

import com.zenika.thezaurus.util.TextSearch;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

public record TalkFilter(String field, String operator, List<String> values) {

    public Predicate<Talk> predicate() {
        if (field == null
                || operator == null
                || values == null
                || values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw invalid();
        }
        return switch (field) {
            case "title" -> text(Talk::title, false);
            case "description" -> text(Talk::description, false);
            case "notes" -> text(Talk::notes, true);
            case "slides" -> text(Talk::slides, true);
            case "replay" -> text(Talk::replay, true);
            case "office" -> choice(Talk::office, false);
            case "format" -> choice(Talk::format, false);
            case "language" -> choice(Talk::language, true);
            case "visibility" ->
                choice(
                        talk -> Objects.requireNonNullElse(talk.visibility(), Visibility.PRIVATE)
                                .name(),
                        false);
            case "status" ->
                choice(
                        talk -> Objects.requireNonNullElse(talk.status(), TalkStatus.PLANNED)
                                .name(),
                        false);
            case "conference" -> conference();
            case "conferenceStatus" -> choice(TalkFilter::conferenceStatus, false);
            case "speakers" -> speakers();
            case "date" -> range(talk -> parseDate(talk.date()), TalkFilter::parseDate, List.of("before", "after"));
            case "audience" -> range(Talk::audience, TalkFilter::parseAudience, List.of("atLeast", "atMost"));
            default -> throw invalid();
        };
    }

    private Predicate<Talk> text(Function<Talk, String> fieldValue, boolean optional) {
        if ("contains".equals(operator) && values.size() == 1) {
            return talk -> TextSearch.contains(fieldValue.apply(talk), values.getFirst());
        }
        return presence(talk -> hasText(fieldValue.apply(talk)), optional);
    }

    private Predicate<Talk> choice(Function<Talk, String> fieldValue, boolean optional) {
        if ("oneOf".equals(operator) && !values.isEmpty()) {
            return talk -> {
                String value = fieldValue.apply(talk);
                return value != null && values.contains(value);
            };
        }
        return presence(talk -> hasText(fieldValue.apply(talk)), optional);
    }

    public static String conferenceStatus(Talk talk) {
        if (talk.conference() == null
                || (!hasText(talk.conference().getId())
                        && !hasText(talk.conference().getName()))
                || talk.status() == null) return null;
        var outcome = ConferenceTalkStatus.fromTalkStatus(talk.status().name());
        return outcome == null ? null : outcome.name();
    }

    private static final String NAME_PREFIX = "name:";
    private static final String EMAIL_PREFIX = "email:";

    public List<ConferenceReference> conferenceReferences() {
        return values.stream()
                .map(value -> value.startsWith(NAME_PREFIX)
                        ? new ConferenceReference(ConferenceReference.Kind.NAME, value.substring(NAME_PREFIX.length()))
                        : new ConferenceReference(
                                ConferenceReference.Kind.ID, value.startsWith("id:") ? value.substring(3) : value))
                .toList();
    }

    private Predicate<Talk> conference() {
        if ("oneOf".equals(operator)) {
            if (values.isEmpty()) {
                throw invalid();
            }
            var references = conferenceReferences();
            return talk -> {
                Conference conference = talk.conference();
                if (conference == null) return false;
                if (hasText(conference.getId())) {
                    return references.contains(
                            new ConferenceReference(ConferenceReference.Kind.ID, conference.getId()));
                }
                return hasText(conference.getName())
                        && references.contains(
                                new ConferenceReference(ConferenceReference.Kind.NAME, conference.getName()));
            };
        }
        return presence(
                talk -> talk.conference() != null
                        && (hasText(talk.conference().getId())
                                || hasText(talk.conference().getName())),
                true);
    }

    public record ConferenceReference(Kind kind, String value) {
        public enum Kind {
            ID,
            NAME
        }
    }

    private Predicate<Talk> speakers() {
        if (!"oneOf".equals(operator) || values.isEmpty()) {
            throw invalid();
        }
        var references = values.stream().map(SpeakerReference::decode).toList();
        return talk -> talk.speakers() != null
                && talk.speakers().stream()
                        .filter(Objects::nonNull)
                        .anyMatch(speaker -> references.stream().anyMatch(reference -> reference.matches(speaker)));
    }

    private record SpeakerReference(Kind kind, String value) {
        private enum Kind {
            EMAIL,
            NAME
        }

        static SpeakerReference decode(String encoded) {
            if (encoded.startsWith(EMAIL_PREFIX) && encoded.length() > EMAIL_PREFIX.length()) {
                return new SpeakerReference(Kind.EMAIL, encoded.substring(EMAIL_PREFIX.length()));
            }
            if (encoded.startsWith(NAME_PREFIX) && encoded.length() > NAME_PREFIX.length()) {
                return new SpeakerReference(Kind.NAME, encoded.substring(NAME_PREFIX.length()));
            }
            throw invalid();
        }

        boolean matches(User speaker) {
            return switch (kind) {
                case EMAIL ->
                    value.equalsIgnoreCase(Objects.toString(speaker.email(), "").trim());
                case NAME -> TextSearch.equals(speaker.name(), value);
            };
        }
    }

    private <T extends Comparable<T>> Predicate<Talk> range(
            Function<Talk, T> fieldValue, Function<String, T> parse, List<String> comparisons) {
        if (operator.equals("present") || operator.equals("missing")) {
            return presence(talk -> fieldValue.apply(talk) != null, true);
        }
        int expected = operator.equals("between") ? 2 : 1;
        if (values.size() != expected) {
            throw invalid();
        }
        T first = parse.apply(values.getFirst());
        T last = parse.apply(values.getLast());
        if (first == null || last == null || first.compareTo(last) > 0) {
            throw invalid();
        }
        Predicate<T> comparison =
                switch (operator) {
                    case "equals" -> value -> value.compareTo(first) == 0;
                    case "between" -> value -> value.compareTo(first) >= 0 && value.compareTo(last) <= 0;
                    default -> {
                        if (!comparisons.contains(operator)) {
                            throw invalid();
                        }
                        yield switch (operator) {
                            case "before" -> value -> value.compareTo(first) < 0;
                            case "after" -> value -> value.compareTo(first) > 0;
                            case "atLeast" -> value -> value.compareTo(first) >= 0;
                            default -> value -> value.compareTo(first) <= 0;
                        };
                    }
                };
        return talk -> {
            T value = fieldValue.apply(talk);
            return value != null && comparison.test(value);
        };
    }

    private Predicate<Talk> presence(Predicate<Talk> present, boolean optional) {
        if (!optional || !values.isEmpty()) {
            throw invalid();
        }
        return switch (operator) {
            case "present" -> present;
            case "missing" -> present.negate();
            default -> throw invalid();
        };
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static LocalDate parseDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static Integer parseAudience(String value) {
        try {
            int audience = Integer.parseInt(value);
            return audience < 0 ? null : audience;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Filtre de talk invalide");
    }
}
