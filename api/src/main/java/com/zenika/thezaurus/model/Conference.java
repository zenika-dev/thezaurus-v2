package com.zenika.thezaurus.model;

import com.google.cloud.firestore.annotation.IgnoreExtraProperties;
import jakarta.validation.constraints.NotBlank;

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
        ConferenceReach reach) {

    public Conference {
        // Firestore passes null for counters missing from older conference documents.
        submittedTalksAmount = submittedTalksAmount == null ? 0 : submittedTalksAmount;
        acceptedTalksAmount = acceptedTalksAmount == null ? 0 : acceptedTalksAmount;
        pendingTalksAmount = pendingTalksAmount == null ? 0 : pendingTalksAmount;
        rejectedTalksAmount = rejectedTalksAmount == null ? 0 : rejectedTalksAmount;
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
                reach);
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public ConferencePeriod getDate() {
        return date;
    }

    public String getCfpLink() {
        return cfpLink;
    }

    public Location getLocation() {
        return location;
    }

    public String getCfpStatus() {
        return cfpStatus;
    }

    public int getSubmittedTalksAmount() {
        return submittedTalksAmount;
    }

    public int getAcceptedTalksAmount() {
        return acceptedTalksAmount;
    }

    public int getPendingTalksAmount() {
        return pendingTalksAmount;
    }

    public int getRejectedTalksAmount() {
        return rejectedTalksAmount;
    }

    public String getCfpOpeningDate() {
        return cfpOpeningDate;
    }

    public String getCfpClosingDate() {
        return cfpClosingDate;
    }

    public ConferenceType getType() {
        return type;
    }

    public ConferenceReach getReach() {
        return reach;
    }
}
