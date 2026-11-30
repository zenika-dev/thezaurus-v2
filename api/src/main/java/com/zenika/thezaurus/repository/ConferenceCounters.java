package com.zenika.thezaurus.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.Transaction;
import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.ConferenceTalkStatus;
import com.zenika.thezaurus.model.Talk;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

/** All reads (including first-time initialization) must precede writes in the caller's transaction. */
final class ConferenceCounters {
    static final String VERSION_FIELD = "conferenceStatisticsVersion";
    static final long VERSION = 2L;
    static final Counts ZERO = new Counts(0, 0, 0);
    static final String SUBMITTED_FIELD = "submittedTalksAmount";
    static final String ACCEPTED_FIELD = "acceptedTalksAmount";
    static final String PENDING_FIELD = "pendingTalksAmount";
    static final String REJECTED_FIELD = "rejectedTalksAmount";

    record Counts(long pending, long accepted, long rejected) {
        long submitted() {
            return pending + accepted + rejected;
        }

        Counts plus(Counts other) {
            return new Counts(pending + other.pending, accepted + other.accepted, rejected + other.rejected);
        }

        Counts minus(Counts other) {
            return new Counts(pending - other.pending, accepted - other.accepted, rejected - other.rejected);
        }

        boolean isZero() {
            return equals(ZERO);
        }

        void applyTo(Conference conference) {
            conference.setSubmittedTalksAmount(Math.toIntExact(submitted()));
            conference.setAcceptedTalksAmount(Math.toIntExact(accepted()));
            conference.setPendingTalksAmount(Math.toIntExact(pending()));
            conference.setRejectedTalksAmount(Math.toIntExact(rejected()));
        }

        Map<String, Object> fields() {
            if (!valid()) {
                throw new IllegalStateException("Compteurs de conférence incohérents");
            }
            return Map.of(
                    SUBMITTED_FIELD,
                    submitted(),
                    ACCEPTED_FIELD,
                    accepted,
                    PENDING_FIELD,
                    pending,
                    REJECTED_FIELD,
                    rejected,
                    VERSION_FIELD,
                    VERSION);
        }

        boolean valid() {
            return pending >= 0
                    && accepted >= 0
                    && rejected >= 0
                    && pending <= Integer.MAX_VALUE
                    && accepted <= Integer.MAX_VALUE
                    && rejected <= Integer.MAX_VALUE
                    && submitted() <= Integer.MAX_VALUE;
        }
    }

    static Counts contribution(Object status) {
        return switch (ConferenceTalkStatus.fromTalkStatus(String.valueOf(status))) {
            case SUBMITTED -> new Counts(1, 0, 0);
            case ACCEPTED -> new Counts(0, 1, 0);
            case REJECTED -> new Counts(0, 0, 1);
            case null -> ZERO;
        };
    }

    static String conferenceId(DocumentSnapshot talk) {
        Object value = talk.get("conference.id");
        return value instanceof String id && TalkRepository.isConferenceDocumentId(id) ? id : null;
    }

    static boolean isLegacy(DocumentSnapshot conference) {
        return Long.valueOf(1L).equals(conference.getLong(VERSION_FIELD));
    }

    static boolean initialized(DocumentSnapshot conference) {
        return storedCounts(conference).isPresent();
    }

    private static Optional<Counts> storedCounts(DocumentSnapshot conference) {
        if (!Long.valueOf(VERSION).equals(conference.getLong(VERSION_FIELD))) return Optional.empty();
        Long submitted = conference.getLong(SUBMITTED_FIELD);
        Long pending = conference.getLong(PENDING_FIELD);
        Long accepted = conference.getLong(ACCEPTED_FIELD);
        Long rejected = conference.getLong(REJECTED_FIELD);
        if (submitted == null || pending == null || accepted == null || rejected == null) return Optional.empty();
        Counts counts = new Counts(pending, accepted, rejected);
        return counts.valid() && counts.submitted() == submitted ? Optional.of(counts) : Optional.empty();
    }

    static Counts read(Transaction transaction, DocumentSnapshot conference, CollectionReference talks, String id)
            throws ExecutionException, InterruptedException {
        var stored = storedCounts(conference);
        if (stored.isPresent()) return stored.get();
        // The query and version marker commit atomically with any talk mutation. On conflict,
        // Firestore retries against a fresh snapshot instead of overwriting concurrent deltas.
        return count(transaction.get(talks.whereEqualTo("conference.id", id)).get());
    }

    static Counts readLegacyCounts(CollectionReference talks, String id)
            throws ExecutionException, InterruptedException {
        return count(talks.whereEqualTo("conference.id", id).get().get());
    }

    static Map<String, Counts> readLegacyCounts(CollectionReference talks, List<String> ids)
            throws ExecutionException, InterruptedException {
        var countsByConference = new HashMap<String, Counts>();
        var snapshot = talks.whereIn("conference.id", ids).get().get();
        for (var talk : snapshot.getDocuments()) {
            countsByConference.merge(talk.getString("conference.id"), storedContribution(talk), Counts::plus);
        }
        return countsByConference;
    }

    private static Counts count(QuerySnapshot snapshot) {
        Counts counts = ZERO;
        for (DocumentSnapshot talk : snapshot.getDocuments()) counts = counts.plus(storedContribution(talk));
        return counts;
    }

    static Counts storedContribution(DocumentSnapshot document) {
        try {
            if (document.toObject(Talk.class) == null) return ZERO;
            return contribution(document.get("status"));
        } catch (RuntimeException invalidTalk) {
            // An unreadable talk is also excluded from the search results linked by the counters.
            return ZERO;
        }
    }

    static void write(Transaction transaction, DocumentReference reference, Counts counts) {
        transaction.update(reference, counts.fields());
    }

    /** Read phase only: callers must prepare ALL updates before applying any of them. */
    static Optional<Update> applyDelta(
            Transaction transaction, DocumentSnapshot conference, CollectionReference talks, String id, Counts delta)
            throws ExecutionException, InterruptedException {
        if (!conference.exists() || (delta.isZero() && initialized(conference))) return Optional.empty();
        return Optional.of(new Update(
                conference.getReference(),
                read(transaction, conference, talks, id).plus(delta)));
    }

    record Update(DocumentReference reference, Counts counts) {
        void write(Transaction transaction) {
            ConferenceCounters.write(transaction, reference, counts);
        }
    }

    private ConferenceCounters() {}
}
