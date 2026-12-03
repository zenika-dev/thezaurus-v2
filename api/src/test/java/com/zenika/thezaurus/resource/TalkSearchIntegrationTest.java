package com.zenika.thezaurus.resource;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkFilterQuery;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.repository.IndexedTalkSearch;
import com.zenika.thezaurus.repository.TalkRepository;
import com.zenika.thezaurus.resource.response.TalkResponse;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@QuarkusTest
@TestProfile(TalkSearchIntegrationTest.LocalProfile.class)
@TestSecurity(user = TalkSearchIntegrationTest.CONSULTANT_EMAIL, roles = Role.Names.CONSULTANT)
@EnabledIfSystemProperty(named = "talk-search.integration", matches = "true")
class TalkSearchIntegrationTest {
    static final String CONSULTANT_EMAIL = "elodie@example.test";

    @Inject
    Firestore firestore;

    @Inject
    ObjectMapper json;

    @Inject
    TalkRepository repository;

    @Inject
    IndexedTalkSearch search;

    @ConfigProperty(name = "thezaurus.firestore.collection.prefix")
    String collection;

    public static class LocalProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            String prefix = "search_test_" + UUID.randomUUID().toString().replace("-", "");
            return Map.of(
                    "quarkus.google.cloud.project-id", "local-dev",
                    "quarkus.google.cloud.firestore.database-id", "(default)",
                    "quarkus.google.cloud.firestore.host-override", "localhost:9000",
                    "quarkus.google.cloud.firestore.use-emulator-credentials", "true",
                    "thezaurus.firestore.collection.prefix", prefix,
                    "thezaurus.feedback-reminder.enabled", "false",
                    "thezaurus.talk-search.enabled", "true");
        }
    }

    @Test
    void compareWithGetTalks() throws Exception {
        var fixtures = List.of(
                new Fixture(
                        "a",
                        "Sécurité Kubernetes",
                        "Observer les clusters",
                        "paris",
                        "fr",
                        "DONE",
                        "2026-05-15",
                        0,
                        "",
                        "Élodie"),
                new Fixture(
                        "b",
                        "Sécurité Java",
                        "Introduction",
                        "nantes",
                        "fr",
                        "ACCEPTED",
                        "2026-05-15",
                        10,
                        "https://example.test/replay",
                        "Élodie"),
                new Fixture(
                        "c",
                        "Kubernetes en pratique",
                        "Déploiement",
                        "paris",
                        "en",
                        "DONE",
                        "2026-05-14",
                        0,
                        "",
                        "Alex"),
                new Fixture(
                        "d", "Sécurité progressive", "Kubernetes", "paris", "fr", "DONE", "2026-05-16", 0, " ", "Alex"),
                new Fixture(
                        "e", "Écosystèmes distribués", "Infrastructure", "lyon", "fr", "PLANNED", "", 0, "", "Alex"),
                new Fixture(
                        "f", "Java moderne", "Infrastructure", "paris", "fr", "DONE", "2026-05-15", 0, "", "Élodie"),
                new Fixture("g", "abc bcd cde", "Infrastructure", "lyon", "fr", "PLANNED", "", 0, "", "Alex"),
                new Fixture("h", "abcde C++ 🔍", "Infrastructure", "lyon", "fr", "PLANNED", "", 0, "", "Alex"));
        try {
            seed(fixtures);
            awaitIndexedTotal("", fixtures.size());
            var filterOptions = search.findFilterOptions().orElseThrow();
            assertEquals(repository.findFilterOptions(), filterOptions);
            assertEquals(
                    json.readTree(json.writeValueAsBytes(filterOptions)),
                    json.readTree(given().get("/talks/filter-options")
                            .then()
                            .statusCode(200)
                            .extract()
                            .asString()));
            var combined = List.of(
                    new TalkFilter("office", "oneOf", List.of("paris", "nantes")),
                    new TalkFilter("status", "oneOf", List.of("DONE", "ACCEPTED")),
                    new TalkFilter("language", "oneOf", List.of("fr")),
                    new TalkFilter("date", "between", List.of("2026-05-15", "2026-05-16")),
                    new TalkFilter("audience", "equals", List.of("0")),
                    new TalkFilter("replay", "missing", List.of()));

            compare("filtres combinés p0", "", combined, 0, 2, new Result(List.of("d", "f"), 3));
            compare("filtres combinés p1", "", combined, 1, 2, new Result(List.of("a"), 3));
            compare("filtres + texte", "securite", combined, 0, 10, new Result(List.of("d", "a"), 2));
            compare("accent retiré", "elodie", List.of(), 0, 10, new Result(List.of("f", "b", "a"), 3));
            compare("accent et majuscules", "SÉCURITÉ", List.of(), 0, 10, new Result(List.of("d", "b", "a"), 3));
            compare("préfixe", "kuber", List.of(), 0, 10, new Result(List.of("d", "a", "c"), 3));
            compare("fragment interne", "bernet", List.of(), 0, 10, new Result(List.of("d", "a", "c"), 3));
            compare(
                    "filtre intervenant sans présélection",
                    "",
                    List.of(new TalkFilter("speakers", "oneOf", List.of("name:Élodie"))),
                    0,
                    2,
                    new Result(List.of("f", "b"), 3));
            compare("page éloignée avec texte", "bernet", List.of(), Integer.MAX_VALUE, 10, new Result(List.of(), 3));
            compare("page éloignée structurée", "", combined, Integer.MAX_VALUE, 10, new Result(List.of(), 3));
            compare("deux fragments", "curit bernet", List.of(), 0, 10, new Result(List.of("d", "a"), 2));
            compare("second fragment absent", "bernet introuvable", List.of(), 0, 10, new Result(List.of(), 0));
            compare(
                    "title contains à cheval sur deux mots",
                    "",
                    List.of(new TalkFilter("title", "contains", List.of("rité Java"))),
                    0,
                    10,
                    new Result(List.of("b"), 1));
            var titleAndStructured = new ArrayList<>(combined);
            titleAndStructured.add(new TalkFilter("title", "contains", List.of("RITÉ KUBER")));
            compare("contains et filtres combinés p0", "BERNET", titleAndStructured, 0, 1, new Result(List.of("a"), 1));
            compare("contains et filtres combinés p1", "BERNET", titleAndStructured, 1, 1, new Result(List.of(), 1));
            compare(
                    "fragments présents mais disjoints",
                    "",
                    List.of(new TalkFilter("title", "contains", List.of("abcde"))),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            compare(
                    "fragment court avec ponctuation",
                    "",
                    List.of(new TalkFilter("title", "contains", List.of("++"))),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            compare(
                    "fragment d’un seul caractère accentué",
                    "",
                    List.of(new TalkFilter("title", "contains", List.of("É"))),
                    0,
                    10,
                    new Result(List.of("d", "f", "b", "a", "c", "g", "h", "e"), 8));
            compare(
                    "description contient",
                    "",
                    List.of(new TalkFilter("description", "contains", List.of("les CLUSTERS"))),
                    0,
                    10,
                    new Result(List.of("a"), 1));
            compare(
                    "notes contient",
                    "",
                    List.of(new TalkFilter("notes", "contains", List.of("ÉTAPE 7"))),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            compare(
                    "slides contient",
                    "",
                    List.of(new TalkFilter("slides", "contains", List.of("deck.pdf#"))),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            compare(
                    "replay contient",
                    "",
                    List.of(new TalkFilter("replay", "contains", List.of(".test/replay"))),
                    0,
                    10,
                    new Result(List.of("b"), 1));
            compare(
                    "fragment dans le titre, le courriel et la conférence",
                    "abcde sonne pheme",
                    List.of(),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            compare(
                    "fragment Unicode",
                    "🔍",
                    List.of(new TalkFilter("title", "contains", List.of("++ 🔍"))),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            var historical = firestore.collection(collection + "_talks").document("h");
            historical
                    .update("conference", Map.of("id", "a/b", "name", "Nom historique embarqué"))
                    .get();
            awaitIndexedTotal("nom historique embarque", 1);
            compare(
                    "rattachement historique avec barre oblique",
                    "nom historique embarque",
                    List.of(),
                    0,
                    10,
                    new Result(List.of("h"), 1));
            assertEquals(1, repository.migrateLegacyConferences());
            assertEquals(
                    Map.of("name", "Nom historique embarqué"),
                    historical.get().get().get("conference"));
            historical.update("conference", FieldValue.delete()).get();
            verifyFilterOptionsEligibility(fixtures.size());
            verifyLongExactValues(fixtures.size());
            verifyIndexUpdates();
            verifyLongTitles();
            verifyHistoricalAudience();
        } finally {
            var batch = firestore.batch();
            var talks = firestore.collection(collection + "_talks");
            for (var fixture : fixtures) {
                batch.delete(talks.document(fixture.id()));
            }
            batch.commit().get();
        }
    }

    private void verifyIndexUpdates() throws Exception {
        var talks = firestore.collection(collection + "_talks");
        var conferences = firestore.collection(collection + "_conferences");
        String conferenceId = "name:search-updated-conference";
        var conference = conferences.document(conferenceId);
        try {
            conference
                    .set(Map.of("id", conferenceId, "name", "Mise à jour recherche"))
                    .get();
            talks.document("g").update("conference", Map.of("id", conferenceId)).get();
            awaitIndexedTotal("mise jour recherche", 1);
            compare(
                    "identifiant de conférence préfixé",
                    "",
                    List.of(new TalkFilter("conference", "oneOf", List.of("id:" + conferenceId))),
                    0,
                    10,
                    new Result(List.of("g"), 1));
            talks.document("g")
                    .update("conference", Map.of("id", conferenceId, "name", "Ancien nom embarqué"))
                    .get();
            conference
                    .update(Map.of("name", "Nom Firestore valide", "location", "localisation illisible"))
                    .get();
            awaitIndexedTotal("nom firestore valide", 1);
            compare(
                    "nom valide malgré une localisation illisible",
                    "nom firestore valide",
                    List.of(),
                    0,
                    10,
                    new Result(List.of("g"), 1));
            compare(
                    "le nom embarqué ne masque pas le nom Firestore",
                    "ancien nom embarque",
                    List.of(),
                    0,
                    10,
                    new Result(List.of(), 0));
            conference.update("location", FieldValue.delete()).get();
            conference.update("name", List.of("illisible")).get();
            awaitIndexedTotal("mise jour recherche", 0);
            compare(
                    "page indépendante avec une conférence illisible",
                    "bernet",
                    List.of(),
                    0,
                    10,
                    new Result(List.of("d", "a", "c"), 3));
            conference.update("name", "Mise à jour recherche").get();
            awaitIndexedTotal("mise jour recherche", 1);
            assertEquals(
                    1,
                    repository
                            .findPaged(new TalkSearchQuery(0, 10, null, null, "mise jour recherche", null))
                            .total());
            conference.update("acceptedTalksAmount", 7).get();
            awaitIndexedPage(
                    "mise jour recherche",
                    page -> page.total() == 1
                            && page.items().getFirst().conference().acceptedTalksAmount() == 7);
            talks.document("g").update("status", "SUBMITTED").get();
            talks.document("invalid-submission")
                    .set(Map.of(
                            "title", "Candidature illisible",
                            "conference", Map.of("id", conferenceId),
                            "status", "SUBMITTED",
                            "audience", "incorrect"))
                    .get();
            talks.document("h")
                    .update(Map.of("status", "SUBMITTED", "conference", Map.of("id", conferenceId)))
                    .get();
            conference
                    .update(Map.of(
                            "submittedTalksAmount",
                            2,
                            "acceptedTalksAmount",
                            0,
                            "pendingTalksAmount",
                            2,
                            "rejectedTalksAmount",
                            0))
                    .get();
            var linked = List.of(new TalkFilter("conference", "oneOf", List.of("id:" + conferenceId)));
            awaitIndexedPage(
                    "mise jour recherche",
                    page -> page.total() == 2
                            && page.items().getFirst().conference().pendingTalksAmount() == 2);
            var before = httpPage("", linked, 0, 10);
            assertEquals(2, before.path("total").asInt());
            for (var item : before.path("items")) {
                assertEquals(
                        2, item.path("conference").path("pendingTalksAmount").asInt());
            }

            talks.document("g").update("status", "REJECTED").get();
            conference
                    .update(Map.of("pendingTalksAmount", 1, "rejectedTalksAmount", 1))
                    .get();
            awaitIndexedPage(
                    "mise jour recherche",
                    page -> page.total() == 2
                            && page.items().getFirst().conference().rejectedTalksAmount() == 1);
            var after = httpPage("", linked, 0, 10);
            assertEquals(2, after.path("total").asInt());
            for (var item : after.path("items")) {
                assertEquals(
                        1, item.path("conference").path("pendingTalksAmount").asInt());
                assertEquals(
                        1, item.path("conference").path("rejectedTalksAmount").asInt());
            }
            var pending = List.of(linked.getFirst(), new TalkFilter("conferenceStatus", "oneOf", List.of("SUBMITTED")));
            assertEquals(1, httpPage("", pending, 0, 10).path("total").asInt());
            talks.document("h")
                    .update(Map.of("conference", FieldValue.delete(), "status", "PLANNED"))
                    .get();
            conference.update("name", "Conférence renommée").get();
            assertEquals(
                    1,
                    repository
                            .findPaged(new TalkSearchQuery(0, 10, null, null, "renommee", null))
                            .total());
            assertEquals(
                    0,
                    repository
                            .findPaged(new TalkSearchQuery(0, 10, null, null, "mise jour recherche", null))
                            .total());
            awaitIndexedTotal("renommee", 1);
            awaitIndexedTotal("mise jour recherche", 0);
            talks.document("g").delete().get();
            awaitIndexedTotal("renommee", 0);
        } finally {
            talks.document("invalid-submission").delete().get();
            conference.delete().get();
        }
    }

    private void verifyFilterOptionsEligibility(int originalCount) throws Exception {
        var talks = firestore.collection(collection + "_talks");
        try {
            var batch = firestore.batch();
            batch.set(
                    talks.document("options-invalid"),
                    Map.of("title", "Talk invalide", "office", "agence-invalide", "audience", "illisible"));
            batch.set(talks.document("options-valid"), Map.of("title", "Talk valide", "office", "agence-valide"));
            batch.commit().get();
            awaitIndexedTotal("", originalCount + 1);
            repository.delete("missing-talk");
            var cold = repository.findFilterOptions();
            assertEquals(false, cold.offices().contains("agence-invalide"));
            assertEquals(true, cold.offices().contains("agence-valide"));
            repository.delete("missing-talk");
            repository.findPaged(new TalkSearchQuery(0, 10, null, null, "", null));
            assertEquals(cold, repository.findFilterOptions());
            awaitIndexedTotal("", originalCount + 1);
            assertEquals(cold, search.findFilterOptions().orElseThrow());
        } finally {
            var batch = firestore.batch();
            batch.delete(talks.document("options-invalid"));
            batch.delete(talks.document("options-valid"));
            batch.commit().get();
        }
        awaitIndexedTotal("", originalCount);
    }

    private void verifyLongExactValues(int originalCount) throws Exception {
        var talks = firestore.collection(collection + "_talks");
        String format = "a".repeat(8300);
        try {
            var write = firestore.batch();
            write.set(talks.document("large-format-a"), Map.of("title", "Un format historique", "format", format));
            write.set(talks.document("large-format-b"), Map.of("title", "Un autre format", "format", format + "b"));
            write.commit().get();
            awaitIndexedTotal("", originalCount + 2);
            var filters = new TalkFilterQuery(List.of(new TalkFilter("format", "oneOf", List.of(format))));
            var criteria = new TalkSearchQuery(0, 10, null, null, "", null, filters);
            var indexed = search.find(criteria).orElseThrow();
            assertEquals(
                    List.of("large-format-a"),
                    indexed.items().stream().map(Talk::id).toList());
            assertEquals(1, indexed.total());
            assertEquals(json.valueToTree(repository.findPaged(criteria)), json.valueToTree(indexed));
        } finally {
            var write = firestore.batch();
            write.delete(talks.document("large-format-a"));
            write.delete(talks.document("large-format-b"));
            write.commit().get();
            awaitIndexedTotal("", originalCount);
        }
    }

    private void verifyLongTitles() throws Exception {
        var talks = firestore.collection(collection + "_talks");
        String prefix = "z".repeat(4100);
        try {
            var batch = firestore.batch();
            batch.set(talks.document("long-a"), Map.of("title", prefix + " fin Z"));
            batch.set(talks.document("long-z"), Map.of("title", prefix + " fin A"));
            batch.commit().get();
            awaitIndexedTotal("fin", 2);
            compare("titres longs, pagination sans texte", "", List.of(), 6, 1, new Result(List.of("long-z"), 9));
            compare(
                    "titres longs, texte et tri à la fin du titre",
                    "fin",
                    List.of(),
                    0,
                    10,
                    new Result(List.of("long-z", "long-a"), 2));
        } finally {
            var batch = firestore.batch();
            batch.delete(talks.document("long-a"));
            batch.delete(talks.document("long-z"));
            batch.commit().get();
        }
    }

    private void verifyHistoricalAudience() throws Exception {
        var talks = firestore.collection(collection + "_talks");
        var fixtures = Map.of("negative", -0.5, "positive", 0.9, "excluded", -1.2);
        try {
            var batch = firestore.batch();
            fixtures.forEach((id, audience) ->
                    batch.set(talks.document(id), Map.of("title", "Borne historique " + id, "audience", audience)));
            batch.commit().get();
            awaitIndexedTotal("borne historique", fixtures.size());
            compare(
                    "audience historique tronquée à zéro",
                    "borne historique",
                    List.of(new TalkFilter("audience", "equals", List.of("0"))),
                    0,
                    10,
                    new Result(List.of("negative", "positive"), 2));
        } finally {
            var batch = firestore.batch();
            fixtures.keySet().forEach(id -> batch.delete(talks.document(id)));
            batch.commit().get();
        }
    }

    private void seed(List<Fixture> fixtures) throws Exception {
        var talks = firestore.collection(collection + "_talks");
        var batch = firestore.batch();
        for (var f : fixtures) {
            var document = new LinkedHashMap<String, Object>(Map.of(
                    "title",
                    f.title(),
                    "description",
                    f.description(),
                    "office",
                    f.office(),
                    "language",
                    f.language(),
                    "status",
                    f.status(),
                    "date",
                    f.date(),
                    "audience",
                    f.audience(),
                    "replay",
                    f.replay()));
            boolean withLinks = f.id().equals("h");
            document.put(
                    "speakers",
                    List.of(Map.of("name", f.speaker(), "email", withLinks ? "personne@example.test" : "")));
            if (withLinks) {
                document.put("notes", "Étape 7 — exercices et ressources");
                document.put("slides", "https://example.test/deck.pdf#intro");
                document.put("conference", Map.of("name", "Conférence Éphémère"));
            }
            batch.set(talks.document(f.id()), document);
        }
        batch.commit().get();
    }

    private void awaitIndexedTotal(String query, int count) throws Exception {
        awaitIndexedPage(query, page -> page.total() == count);
    }

    private void awaitIndexedPage(String query, java.util.function.Predicate<PagedResult<Talk>> condition)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
        var filters = new TalkFilterQuery(List.of());
        do {
            var result = search.find(new TalkSearchQuery(0, 1, null, null, query, null, filters));
            if (result.filter(condition).isPresent()) {
                return;
            }
            Thread.sleep(200);
        } while (System.nanoTime() < deadline);
        throw new IllegalStateException("Index Lucene indisponible ou incomplet pour " + query);
    }

    private void compare(String label, String query, List<TalkFilter> filters, int page, int size, Result expected)
            throws Exception {
        var indexed = search.find(
                        new TalkSearchQuery(page, size, null, null, query, null, new TalkFilterQuery(filters)))
                .orElseThrow();
        assertEquals(
                expected,
                new Result(indexed.items().stream().map(Talk::id).toList(), Math.toIntExact(indexed.total())),
                label);
        var fallback = repository.findPaged(
                new TalkSearchQuery(page, size, null, null, query, null, new TalkFilterQuery(filters)));
        assertEquals(json.valueToTree(fallback), json.valueToTree(indexed), label + " Firestore");
        var response = new PagedResult<>(
                indexed.items().stream()
                        .map(talk -> new TalkResponse(talk, talk.canBeEditedBy(CONSULTANT_EMAIL, false)))
                        .toList(),
                indexed.total(),
                indexed.page(),
                indexed.pageSize(),
                indexed.totalPages());
        assertEquals(
                json.readTree(json.writeValueAsBytes(response)), httpPage(query, filters, page, size), label + " HTTP");
    }

    private JsonNode httpPage(String query, List<TalkFilter> filters, int page, int size) throws Exception {
        return json.readTree(given().queryParam("q", query)
                .queryParam("filters", json.writeValueAsString(filters))
                .queryParam("page", page)
                .queryParam("pageSize", size)
                .get("/talks")
                .then()
                .statusCode(200)
                .extract()
                .asString());
    }

    private record Result(List<String> ids, int total) {}

    private record Fixture(
            String id,
            String title,
            String description,
            String office,
            String language,
            String status,
            String date,
            int audience,
            String replay,
            String speaker) {}
}
