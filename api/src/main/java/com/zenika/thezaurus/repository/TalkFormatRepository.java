package com.zenika.thezaurus.repository;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.zenika.thezaurus.model.TalkFormat;
import com.zenika.thezaurus.model.TalkFormat.Scope;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class TalkFormatRepository {
    private static final String ENTRIES = "entries";

    // Immutable initial data. The catalogue document is created only once.
    private static final List<TalkFormat> INITIAL = List.of(
            new TalkFormat("quicky", "Quicky (15 minutes)", Scope.DEFAULT, false),
            new TalkFormat("tools-in-action", "Tools in action (30 minutes)", Scope.DEFAULT, false),
            new TalkFormat("conference", "Conférence (50 minutes)", Scope.DEFAULT, false),
            new TalkFormat("workshop", "Workshop (120 minutes)", Scope.DEFAULT, false),
            new TalkFormat("universite", "Université (180 minutes)", Scope.DEFAULT, false));

    @Inject
    Firestore firestore;

    @Inject
    @ConfigProperty(name = "thezaurus.firestore.collection.prefix")
    Optional<String> collectionPrefix;

    private DocumentReference catalogue() {
        return firestore
                .collection(FirestoreCollections.name(collectionPrefix, "configuration"))
                .document("talk-formats");
    }

    public void initialize() throws ExecutionException, InterruptedException {
        FirestoreTransactions.run(firestore, transaction -> {
            DocumentReference reference = catalogue();
            if (!transaction.get(reference).get().exists()) {
                transaction.create(reference, payload(INITIAL));
            }
            return null;
        });
    }

    public List<TalkFormat> findAll() throws ExecutionException, InterruptedException {
        return decode(catalogue().get().get());
    }

    List<TalkFormat> read(Transaction transaction) throws ExecutionException, InterruptedException {
        return decode(transaction.get(catalogue()).get());
    }

    @SuppressWarnings("unchecked")
    private List<TalkFormat> decode(DocumentSnapshot document) {
        if (!document.exists()) return List.of();
        var entries = (List<Map<String, Object>>) document.get(ENTRIES);
        return entries.stream()
                .map(entry -> new TalkFormat(
                        (String) entry.get("id"),
                        (String) entry.get("label"),
                        Scope.valueOf((String) entry.get("scope")),
                        Boolean.TRUE.equals(entry.get("archived"))))
                .toList();
    }

    private Map<String, Object> payload(List<TalkFormat> formats) {
        return Map.of(
                ENTRIES,
                formats.stream()
                        .map(format -> Map.of(
                                "id",
                                format.id(),
                                "label",
                                format.label(),
                                "scope",
                                format.scope().name(),
                                "archived",
                                format.archived()))
                        .toList());
    }

    public TalkFormat save(String id, String label, Scope scope, boolean archived)
            throws ExecutionException, InterruptedException {
        return FirestoreTransactions.run(firestore, transaction -> {
            List<TalkFormat> formats = read(transaction);
            TalkFormat updated = change(formats, id, label, scope, archived);
            write(transaction, formats, updated);
            return updated;
        });
    }

    public TalkFormat setArchived(String id, boolean archived) throws ExecutionException, InterruptedException {
        return FirestoreTransactions.run(firestore, transaction -> {
            List<TalkFormat> formats = read(transaction);
            TalkFormat current = formats.stream()
                    .filter(format -> format.id().equals(id))
                    .findFirst()
                    .orElseThrow(() -> new WebApplicationException("Format introuvable.", 404));
            if (current.archived() == archived) return current;

            TalkFormat updated = new TalkFormat(current.id(), current.label(), current.scope(), archived);
            write(transaction, formats, updated);
            return updated;
        });
    }

    TalkFormat change(List<TalkFormat> formats, String id, String label, Scope scope, boolean archived) {
        if (label == null || label.isBlank() || label.strip().length() > 75 || scope == null) {
            throw new WebApplicationException("Le libellé et la portée sont requis (75 caractères maximum).", 400);
        }
        if (id != null && formats.stream().noneMatch(format -> format.id().equals(id))) {
            throw new WebApplicationException("Format introuvable.", 404);
        }
        String trimmed = label.strip();
        String normalized = trimmed.toLowerCase(Locale.ROOT);
        if (formats.stream()
                .anyMatch(format -> !format.id().equals(id)
                        && format.label().toLowerCase(Locale.ROOT).equals(normalized))) {
            throw new WebApplicationException("Ce libellé est déjà utilisé.", 409);
        }
        return new TalkFormat(id == null ? UUID.randomUUID().toString() : id, trimmed, scope, archived);
    }

    void write(Transaction transaction, List<TalkFormat> formats, TalkFormat updated) {
        var next = new ArrayList<>(formats);
        int index = formats.stream().map(TalkFormat::id).toList().indexOf(updated.id());
        if (index >= 0) next.set(index, updated);
        else next.add(updated);
        transaction.set(catalogue(), payload(next));
    }

    public static List<TalkFormat> eligible(List<TalkFormat> formats, List<String> selection) {
        var selected = new HashSet<>(selection);
        return formats.stream()
                .filter(format -> !format.archived())
                .filter(format -> selected.isEmpty() ? format.scope() == Scope.DEFAULT : selected.contains(format.id()))
                .toList();
    }

    public Map<String, Long> counts() throws ExecutionException, InterruptedException {
        var counts = new java.util.HashMap<String, Long>();
        for (var talk : firestore
                .collection(FirestoreCollections.talks(collectionPrefix))
                .select("format")
                .get()
                .get()) {
            String id = talk.getString("format");
            if (id != null) counts.merge(id, 1L, Long::sum);
        }
        return counts;
    }
}
