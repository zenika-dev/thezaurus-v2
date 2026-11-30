package com.zenika.thezaurus.model;

import jakarta.validation.constraints.NotBlank;

@com.google.cloud.firestore.annotation.IgnoreExtraProperties
public class Conference {
    private String id;

    @NotBlank
    private String name;

    private ConferencePeriod date;
    private String cfpLink;
    private Location location;
    private String cfpStatus;
    private int submittedTalksAmount;
    private int acceptedTalksAmount;
    private int pendingTalksAmount;
    private int rejectedTalksAmount;
    private String cfpOpeningDate;
    private String cfpClosingDate;
    private ConferenceType type;
    private ConferenceReach reach;

    public Conference() {}

    public Conference(String id, String name, ConferencePeriod date) {
        this.id = id;
        this.name = name;
        this.date = date;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public ConferencePeriod getDate() {
        return date;
    }

    public void setDate(ConferencePeriod date) {
        this.date = date;
    }

    public String getCfpLink() {
        return cfpLink;
    }

    public void setCfpLink(String cfpLink) {
        this.cfpLink = cfpLink;
    }

    public Location getLocation() {
        return location;
    }

    public void setLocation(Location location) {
        this.location = location;
    }

    public String getCfpStatus() {
        return cfpStatus;
    }

    public void setCfpStatus(String cfpStatus) {
        this.cfpStatus = cfpStatus;
    }

    public int getSubmittedTalksAmount() {
        return submittedTalksAmount;
    }

    public void setSubmittedTalksAmount(int submittedTalksAmount) {
        this.submittedTalksAmount = submittedTalksAmount;
    }

    public int getAcceptedTalksAmount() {
        return acceptedTalksAmount;
    }

    public void setAcceptedTalksAmount(int acceptedTalksAmount) {
        this.acceptedTalksAmount = acceptedTalksAmount;
    }

    public int getPendingTalksAmount() {
        return pendingTalksAmount;
    }

    public void setPendingTalksAmount(int pendingTalksAmount) {
        this.pendingTalksAmount = pendingTalksAmount;
    }

    public int getRejectedTalksAmount() {
        return rejectedTalksAmount;
    }

    public void setRejectedTalksAmount(int rejectedTalksAmount) {
        this.rejectedTalksAmount = rejectedTalksAmount;
    }

    public String getCfpOpeningDate() {
        return cfpOpeningDate;
    }

    public void setCfpOpeningDate(String cfpOpeningDate) {
        this.cfpOpeningDate = cfpOpeningDate;
    }

    public String getCfpClosingDate() {
        return cfpClosingDate;
    }

    public void setCfpClosingDate(String cfpClosingDate) {
        this.cfpClosingDate = cfpClosingDate;
    }

    public ConferenceType getType() {
        return type;
    }

    public void setType(ConferenceType type) {
        this.type = type;
    }

    public ConferenceReach getReach() {
        return reach;
    }

    public void setReach(ConferenceReach reach) {
        this.reach = reach;
    }
}
