package com.zenika.thezaurus.model;

/** Résultat d'une candidature dérivé du cycle de vie du talk. */
public enum ConferenceTalkStatus {
    SUBMITTED,
    ACCEPTED,
    REJECTED;

    public static ConferenceTalkStatus fromTalkStatus(String status) {
        return switch (status) {
            case "SUBMITTED" -> SUBMITTED;
            case "ACCEPTED", "DONE" -> ACCEPTED;
            case "REJECTED" -> REJECTED;
            case null, default -> null;
        };
    }
}
