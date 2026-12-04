package com.zenika.thezaurus.model;

import com.google.cloud.firestore.annotation.IgnoreExtraProperties;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

@IgnoreExtraProperties
public record Conference(
        String id,
        @NotBlank String name,
        ConferencePeriod date,
        String cfpLink,
        Location location,
        String cfpStatus,
        Integer submittedTalksAmount,
        Integer acceptedTalksAmount,
        Integer pendingTalksAmount,
        Integer rejectedTalksAmount,
        String cfpOpeningDate,
        String cfpClosingDate,
        ConferenceType type,
        ConferenceReach reach,
        List<String> acceptedFormatIds) {

    public Conference {
        acceptedFormatIds = acceptedFormatIds == null ? List.of() : List.copyOf(acceptedFormatIds);
        // Firestore passes null for counters missing from older conference documents.
        submittedTalksAmount = submittedTalksAmount == null ? 0 : submittedTalksAmount;
        acceptedTalksAmount = acceptedTalksAmount == null ? 0 : acceptedTalksAmount;
        pendingTalksAmount = pendingTalksAmount == null ? 0 : pendingTalksAmount;
        rejectedTalksAmount = rejectedTalksAmount == null ? 0 : rejectedTalksAmount;
    }

    public Conference(
            String id,
            String name,
            ConferencePeriod date,
            String cfpLink,
            Location location,
            String cfpStatus,
            Integer submitted,
            Integer accepted,
            Integer pending,
            Integer rejected,
            String cfpOpeningDate,
            String cfpClosingDate,
            ConferenceType type,
            ConferenceReach reach) {
        this(
                id,
                name,
                date,
                cfpLink,
                location,
                cfpStatus,
                submitted,
                accepted,
                pending,
                rejected,
                cfpOpeningDate,
                cfpClosingDate,
                type,
                reach,
                List.of());
    }

    public Conference withAcceptedFormatIds(List<String> selection) {
        return new Conference(
                id,
                name,
                date,
                cfpLink,
                location,
                cfpStatus,
                submittedTalksAmount,
                acceptedTalksAmount,
                pendingTalksAmount,
                rejectedTalksAmount,
                cfpOpeningDate,
                cfpClosingDate,
                type,
                reach,
                selection);
    }

    public Conference(String id, String name, ConferencePeriod date) {
        this(id, name, date, null, null, null, 0, 0, 0, 0, null, null, null, null);
    }

    public Conference withIdAndCounters(String id, int submitted, int accepted, int pending, int rejected) {
        return new Conference(
                id,
                name,
                date,
                cfpLink,
                location,
                cfpStatus,
                submitted,
                accepted,
                pending,
                rejected,
                cfpOpeningDate,
                cfpClosingDate,
                type,
                reach,
                acceptedFormatIds);
    }
}
