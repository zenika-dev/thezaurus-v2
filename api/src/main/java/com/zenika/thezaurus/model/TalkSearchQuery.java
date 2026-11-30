package com.zenika.thezaurus.model;

import java.util.List;
import java.util.Objects;

/** Search criteria after the resource has validated the request and resolved the requesting speaker. */
public record TalkSearchQuery(
        int page,
        int pageSize,
        TalkStatus status,
        String speakerEmail,
        String text,
        String office,
        TalkFilterQuery filters) {
    private static final TalkFilterQuery NO_FILTERS = new TalkFilterQuery(List.of());

    public TalkSearchQuery {
        filters = Objects.requireNonNullElse(filters, NO_FILTERS);
    }

    public TalkSearchQuery(int page, int pageSize, TalkStatus status, String speakerEmail, String text, String office) {
        this(page, pageSize, status, speakerEmail, text, office, NO_FILTERS);
    }

    public boolean matchesFilters(Talk talk) {
        return (status == null || Objects.requireNonNullElse(talk.status(), TalkStatus.PLANNED) == status)
                && (office == null || office.isBlank() || office.equals(talk.office()))
                && matchesSpeaker(talk)
                && filters.test(talk);
    }

    public TalkSearchQuery withSpeakerEmail(String email) {
        return new TalkSearchQuery(page, pageSize, status, email, text, office, filters);
    }

    private boolean matchesSpeaker(Talk talk) {
        if (speakerEmail == null || speakerEmail.isBlank()) {
            return true;
        }
        return talk.speakers() != null
                && talk.speakers().stream()
                        .filter(Objects::nonNull)
                        .map(User::email)
                        .filter(Objects::nonNull)
                        .anyMatch(email -> email.trim().equalsIgnoreCase(speakerEmail.trim()));
    }
}
