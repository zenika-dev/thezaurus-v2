package com.zenika.thezaurus.model;

public record TalkFormat(String id, String label, Scope scope, boolean archived) {
    public enum Scope {
        DEFAULT,
        CONFERENCE_ONLY
    }
}
