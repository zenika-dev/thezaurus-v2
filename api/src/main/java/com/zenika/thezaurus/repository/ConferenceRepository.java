package com.zenika.thezaurus.repository;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.WriteResult;
import com.google.cloud.firestore.encoding.CustomClassMapper;
import com.zenika.thezaurus.model.Conference;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@ApplicationScoped
public class ConferenceRepository {

    @Inject
    Firestore firestore;

    @Inject
    Logger logger;

    @Inject
    @ConfigProperty(name = "thezaurus.firestore.collection.prefix")
    Optional<String> collectionPrefix;

    /** Limite Firestore : un WriteBatch accepte au plus 500 opérations. */
    private static final int BATCH_SIZE = 500;

    private String getCollectionName() {
        return FirestoreCollections.conferences(collectionPrefix);
    }

    public List<Conference> findAll() throws ExecutionException, InterruptedException {
        ApiFuture<QuerySnapshot> query =
                firestore.collection(getCollectionName()).get();
        QuerySnapshot querySnapshot = query.get();
        var conferences = new ArrayList<Conference>();
        for (var document : querySnapshot.getDocuments()) {
            var conference = readConference(document);
            if (conference != null) conferences.add(conference);
        }
        return conferences;
    }

    public Conference findById(String id) throws ExecutionException, InterruptedException {
        DocumentReference docRef = firestore.collection(getCollectionName()).document(id);
        ApiFuture<DocumentSnapshot> future = docRef.get();
        DocumentSnapshot document = future.get();
        if (!document.exists()) {
            return null;
        }
        return readConference(document);
    }

    private Conference readConference(DocumentSnapshot document) throws ExecutionException, InterruptedException {
        return readConference(
                document, () -> firestore.collection(FirestoreCollections.talks(collectionPrefix)), logger);
    }

    static Conference readConference(DocumentSnapshot document, Supplier<CollectionReference> talks, Logger logger)
            throws ExecutionException, InterruptedException {
        Conference conference;
        boolean legacy;
        try {
            conference = document.toObject(Conference.class);
            legacy = ConferenceCounters.isLegacy(document);
        } catch (RuntimeException failure) {
            logger.errorv(failure, "Conférence {0} illisible, document ignoré", document.getId());
            return null;
        }
        if (conference != null && legacy) {
            ConferenceCounters.readLegacyCounts(talks.get(), document.getId()).applyTo(conference);
        }
        return conference;
    }

    public Conference create(Conference conference) throws ExecutionException, InterruptedException {
        if (conference.getId() == null || conference.getId().isEmpty()) {
            conference.setId(UUID.randomUUID().toString());
        }
        DocumentReference docRef = firestore.collection(getCollectionName()).document(conference.getId());
        ConferenceCounters.ZERO.applyTo(conference);
        Map<String, Object> payload = payload(conference);
        payload.put(ConferenceCounters.VERSION_FIELD, ConferenceCounters.VERSION);
        ApiFuture<WriteResult> result = docRef.create(payload);
        result.get();
        return conference;
    }

    public Conference update(String id, Conference conference) throws ExecutionException, InterruptedException {
        conference.setId(id);
        DocumentReference reference = firestore.collection(getCollectionName()).document(id);
        return FirestoreTransactions.run(firestore, transaction -> {
            DocumentSnapshot existing = transaction.get(reference).get();
            if (!existing.exists()) throw new WebApplicationException("Conférence introuvable", 404);
            if (Boolean.TRUE.equals(existing.getBoolean("deleting"))) {
                throw new WebApplicationException("Suppression de la conférence en cours", 409);
            }
            var counts = ConferenceCounters.read(
                    transaction, existing, firestore.collection(FirestoreCollections.talks(collectionPrefix)), id);
            counts.applyTo(conference);
            Map<String, Object> payload = payload(conference);
            payload.putAll(counts.fields());
            transaction.set(reference, payload);
            return conference;
        });
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> payload(Conference conference) {
        return new java.util.HashMap<>((Map<String, Object>) CustomClassMapper.serialize(conference));
    }

    /** Per-conference transactional initialization: safe to retry or resume after a partial failure. */
    public int migrateStatistics() throws ExecutionException, InterruptedException {
        int migrated = 0;
        for (DocumentSnapshot document : firestore
                .collection(getCollectionName())
                .select(
                        ConferenceCounters.VERSION_FIELD,
                        "deleting",
                        ConferenceCounters.SUBMITTED_FIELD,
                        ConferenceCounters.ACCEPTED_FIELD,
                        ConferenceCounters.PENDING_FIELD,
                        ConferenceCounters.REJECTED_FIELD)
                .get()
                .get()
                .getDocuments()) {
            if (ConferenceCounters.initialized(document) || Boolean.TRUE.equals(document.getBoolean("deleting")))
                continue;
            DocumentReference reference = document.getReference();
            boolean changed = FirestoreTransactions.run(firestore, transaction -> {
                DocumentSnapshot current = transaction.get(reference).get();
                if (Boolean.TRUE.equals(current.getBoolean("deleting"))) return false;
                var update = ConferenceCounters.applyDelta(
                        transaction,
                        current,
                        firestore.collection(FirestoreCollections.talks(collectionPrefix)),
                        document.getId(),
                        ConferenceCounters.ZERO);
                update.ifPresent(value -> value.write(transaction));
                return update.isPresent();
            });
            if (changed) migrated++;
        }
        return migrated;
    }

    /**
     * Marque d'abord la conférence pour refuser de nouveaux rattachements. Les conversions
     * se font par transactions de 400 talks, sans écraser leurs autres champs. Une interruption
     * conserve la conférence et sa marque ; relancer la suppression reprend le travail restant.
     */
    public void delete(String id) throws ExecutionException, InterruptedException {
        DocumentReference reference = firestore.collection(getCollectionName()).document(id);
        FirestoreTransactions.run(firestore, transaction -> {
            if (transaction.get(reference).get().exists()) transaction.update(reference, "deleting", true);
            return null;
        });
        boolean finished;
        do {
            finished = FirestoreTransactions.run(firestore, transaction -> {
                DocumentSnapshot conference = transaction.get(reference).get();
                if (!conference.exists()) return true;
                QuerySnapshot talks = transaction
                        .get(firestore
                                .collection(FirestoreCollections.talks(collectionPrefix))
                                .whereEqualTo("conference.id", id)
                                .limit(400))
                        .get();
                if (talks.getDocuments().isEmpty()) {
                    transaction.delete(reference);
                    return true;
                }
                String name = conference.getString("name");
                var removed = ConferenceCounters.ZERO;
                for (DocumentSnapshot talk : talks.getDocuments()) {
                    removed = removed.plus(ConferenceCounters.storedContribution(talk));
                }
                ConferenceCounters.applyDelta(
                                transaction,
                                conference,
                                firestore.collection(FirestoreCollections.talks(collectionPrefix)),
                                id,
                                ConferenceCounters.ZERO.minus(removed))
                        .ifPresent(value -> value.write(transaction));
                for (QueryDocumentSnapshot talk : talks.getDocuments()) {
                    transaction.update(talk.getReference(), "conference", Map.of("name", name));
                }
                return false;
            });
        } while (!finished);
    }
}
