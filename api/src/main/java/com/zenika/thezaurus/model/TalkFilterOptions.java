package com.zenika.thezaurus.model;

import java.util.List;

public record TalkFilterOptions(
        List<Speaker> speakers,
        List<String> offices,
        List<String> formats,
        List<String> languages,
        List<String> conferenceNames) {
    public record Speaker(String name, String email) {}
}
