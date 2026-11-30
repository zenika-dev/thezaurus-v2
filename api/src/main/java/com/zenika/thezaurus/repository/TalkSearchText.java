package com.zenika.thezaurus.repository;

import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.util.TextSearch;
import java.util.Objects;
import java.util.stream.Collectors;

record TalkSearchText(Talk talk, String speakerText) {
    TalkSearchText(Talk talk) {
        this(talk, speakers(talk));
    }

    boolean hasLinkedConference() {
        return TalkRepository.linkedConferenceId(talk) != null;
    }

    boolean matchesDirectly(TextSearch.Query query) {
        var conference = talk.conference();
        return matches(query, conference == null || hasLinkedConference() ? null : conference.getName());
    }

    boolean matches(TextSearch.Query query, String conferenceName) {
        return query.matches(talk.title(), talk.description(), speakerText, conferenceName);
    }

    static String speakers(Talk talk) {
        return talk.speakers() == null
                ? ""
                : talk.speakers().stream()
                        .filter(Objects::nonNull)
                        .map(user -> Objects.toString(user.name(), "") + " " + Objects.toString(user.email(), ""))
                        .collect(Collectors.joining(" "));
    }
}
