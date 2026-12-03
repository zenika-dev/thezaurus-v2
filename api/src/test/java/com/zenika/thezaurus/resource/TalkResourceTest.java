package com.zenika.thezaurus.resource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.zenika.thezaurus.exception.TalkReviewException;
import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkReviewRequest;
import com.zenika.thezaurus.model.TalkReviewResponse;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.model.User;
import com.zenika.thezaurus.model.Visibility;
import com.zenika.thezaurus.service.TalkReviewService;
import com.zenika.thezaurus.service.TalkService;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

@QuarkusTest
@TestSecurity(
        user = "dev@zenika.com",
        roles = {Role.Names.CONSULTANT})
public class TalkResourceTest {

    @InjectMock
    TalkService service;

    @InjectMock
    TalkReviewService talkReviewService;

    @Test
    public void consultantCannotGrantThemselvesEditingRights() throws Exception {
        Talk existing = new Talk(
                        "Title",
                        "Abstract",
                        List.of(User.builder()
                                .name("Jane")
                                .email("jane@zenika.com")
                                .build()),
                        "nantes",
                        TalkStatus.PLANNED,
                        Visibility.PRIVATE)
                .withId("1");
        Mockito.when(service.findById("1")).thenReturn(existing);
        Mockito.when(service.update(Mockito.eq("1"), Mockito.any())).thenReturn(existing);
        given().contentType(ContentType.JSON)
                .body("""
                {"title":"Title","description":"Abstract","office":"nantes",
                 "speakers":[{"name":"Dev","email":"dev@zenika.com"}],
                 "format":"conference","status":"PLANNED","visibility":"PRIVATE"}
                """)
                .when()
                .put("/talks/1")
                .then()
                .statusCode(403);
        Mockito.verify(service, Mockito.never()).update(Mockito.anyString(), Mockito.any());
    }

    private String completeTalk(String email) {
        return """
                {"title":"Title","description":"Abstract","office":"nantes",
                 "speakers":[{"name":"Speaker","email":"%s"}],
                 "format":"conference","status":"PLANNED","visibility":"PRIVATE"}
                """.formatted(email);
    }

    @Test
    public void consultantCanRemoveThemselvesButCannotEditAgain() throws Exception {
        java.util.concurrent.atomic.AtomicReference<Talk> stored =
                new java.util.concurrent.atomic.AtomicReference<>(new Talk(
                                "Title",
                                "Abstract",
                                List.of(User.builder()
                                        .name("Dev")
                                        .email("DEV@zenika.com")
                                        .build()),
                                "nantes",
                                TalkStatus.PLANNED,
                                Visibility.PRIVATE)
                        .withId("1"));
        Mockito.when(service.findById("1")).thenAnswer(invocation -> stored.get());
        Mockito.when(service.update(Mockito.eq("1"), Mockito.any())).thenAnswer(invocation -> {
            stored.set(invocation.getArgument(1));
            return stored.get();
        });
        given().get("/talks/1").then().statusCode(200).body("canEdit", is(true));
        given().contentType(ContentType.JSON)
                .body(completeTalk("replacement@zenika.com"))
                .when()
                .put("/talks/1")
                .then()
                .statusCode(200)
                .body("canEdit", is(false));
        given().contentType(ContentType.JSON)
                .body(completeTalk("dev@zenika.com"))
                .when()
                .put("/talks/1")
                .then()
                .statusCode(403);
    }

    @Test
    @TestSecurity(
            user = "director@zenika.com",
            roles = {Role.Names.DT})
    public void directorCanEditATalkWithoutBeingASpeaker() throws Exception {
        Talk existing = new Talk("1", "Title", "Abstract");
        Mockito.when(service.findById("1")).thenReturn(existing);
        Mockito.when(service.update(Mockito.eq("1"), Mockito.any()))
                .thenAnswer(invocation -> invocation.getArgument(1));
        given().contentType(ContentType.JSON)
                .body(completeTalk("speaker@zenika.com"))
                .when()
                .put("/talks/1")
                .then()
                .statusCode(200)
                .body("canEdit", is(true));
    }

    @Test
    public void lastSpeakerCannotBeRemoved() throws Exception {
        Talk existing = new Talk(
                        "Title",
                        "Abstract",
                        List.of(User.builder()
                                .name("Dev")
                                .email("dev@zenika.com")
                                .build()),
                        "nantes",
                        TalkStatus.DRAFT,
                        Visibility.PRIVATE)
                .withId("1");
        Mockito.when(service.findById("1")).thenReturn(existing);
        given().contentType(ContentType.JSON)
                .body("""
                {"title":"Title","description":"Abstract","office":"nantes","speakers":[],
                 "format":"conference","status":"DRAFT","visibility":"PRIVATE"}
                """)
                .when()
                .put("/talks/1")
                .then()
                .statusCode(400);
    }

    @Test
    @TestSecurity(
            user = "admin@zenika.com",
            roles = {Role.Names.ADMIN})
    public void existingLegacyFormatCanBeKeptButNotIntroduced() throws Exception {
        Talk old = new Talk(
                "1",
                "Title",
                "Abstract",
                List.of(User.builder().name("Speaker").build()),
                "nantes",
                null,
                TalkStatus.PLANNED,
                Visibility.PRIVATE,
                "video",
                null,
                null,
                null,
                null,
                null,
                null);
        Mockito.when(service.findById("1")).thenReturn(old);
        Mockito.when(service.update(Mockito.eq("1"), Mockito.any())).thenAnswer(invocation -> {
            Talk submitted = invocation.getArgument(1);
            if ("training".equals(submitted.format())) {
                throw new jakarta.ws.rs.WebApplicationException("Format indisponible.", 400);
            }
            return submitted;
        });
        given().contentType(ContentType.JSON)
                .body(completeTalk("speaker@zenika.com").replace("conference", "video"))
                .when()
                .put("/talks/1")
                .then()
                .statusCode(200);
        given().contentType(ContentType.JSON)
                .body(completeTalk("speaker@zenika.com").replace("conference", "training"))
                .when()
                .put("/talks/1")
                .then()
                .statusCode(400);
    }

    @Test
    @DisplayName("GET /talks - retourne la liste des talks")
    public void testList() throws Exception {
        Mockito.when(service.findPaged(new TalkSearchQuery(0, 10, null, null, null, null), false))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(
                        Collections.singletonList(new Talk("1", "Titre", "Description")), 1, 0, 10, 1));

        given().when()
                .get("/talks")
                .then()
                .statusCode(200)
                .body("total", is(1))
                .body("items.size()", is(1))
                .body("items[0].id", is("1"))
                .body("items[0].title", is("Titre"))
                .body("items[0].canEdit", is(false));
    }

    @Test
    @TestSecurity(
            user = "admin@zenika.com",
            roles = {Role.Names.ADMIN})
    public void editingEvenADraftRequiresCompleteFields() throws Exception {
        Talk draft = new Talk("1", "Idea", "");
        Mockito.when(service.findById("1")).thenReturn(draft);
        Mockito.when(service.update(Mockito.eq("1"), Mockito.any())).thenReturn(draft);
        given().contentType(ContentType.JSON)
                .body("{\"title\":\"Idea\",\"status\":\"DRAFT\"}")
                .when()
                .put("/talks/1")
                .then()
                .statusCode(400);
    }

    @Test
    @DisplayName("GET /talks/{id} - talk non trouvé - retourne HTTP 404")
    public void testGetNotFound() throws Exception {
        Mockito.when(service.findById("999")).thenReturn(null);

        given().when().get("/talks/999").then().statusCode(404);
    }

    @Test
    @DisplayName("POST /talks - création de talk - retourne HTTP 201")
    public void testCreate() throws Exception {
        Talk input = new Talk(null, "New Talk", "Desc");
        Talk created = new Talk("new-id", "New Talk", "Desc");

        Mockito.when(service.create(Mockito.any(Talk.class))).thenReturn(created);

        given().contentType(ContentType.JSON)
                .body(input)
                .when()
                .post("/talks")
                .then()
                .statusCode(201)
                .body("id", is("new-id"))
                .body("title", is("New Talk"));
    }

    @Test
    public void testCreateWithStructuredSpeakers() throws Exception {
        Talk created = new Talk("new-id", "New Talk", "Desc");
        Mockito.when(service.create(Mockito.any(Talk.class))).thenReturn(created);

        String payload = "{\"title\":\"New Talk\",\"description\":\"Desc\","
                + "\"speakers\":[{\"name\":\"Jane Doe\",\"email\":\"jane@zenika.com\"}]}";

        given().contentType(ContentType.JSON)
                .body(payload)
                .when()
                .post("/talks")
                .then()
                .statusCode(201);

        ArgumentCaptor<Talk> captor = ArgumentCaptor.forClass(Talk.class);
        Mockito.verify(service).create(captor.capture());
        assertEquals(1, captor.getValue().speakers().size());
        assertEquals("Jane Doe", captor.getValue().speakers().get(0).name());
        assertEquals("jane@zenika.com", captor.getValue().speakers().get(0).email());
    }

    @Test
    public void testCreateIgnoresRolesInjectedInSpeakers() throws Exception {
        Talk created = new Talk("new-id", "New Talk", "Desc");
        Mockito.when(service.create(Mockito.any(Talk.class))).thenReturn(created);

        String payload = "{\"title\":\"New Talk\",\"description\":\"Desc\","
                + "\"speakers\":[{\"name\":\"Intrus\",\"email\":\"intrus@evil.com\",\"roles\":[\"ADMIN\"]}]}";

        given().contentType(ContentType.JSON)
                .body(payload)
                .when()
                .post("/talks")
                .then()
                .statusCode(201);

        ArgumentCaptor<Talk> captor = ArgumentCaptor.forClass(Talk.class);
        Mockito.verify(service).create(captor.capture());
        assertNull(
                captor.getValue().speakers().get(0).roles(),
                "Les rôles ne doivent pas pouvoir être injectés depuis un payload client");
    }

    @Test
    @DisplayName("POST /talks - création avec replay et audience - retourne HTTP 201")
    public void testCreateWithReplayAndAudience() throws Exception {
        Talk created = new Talk(
                "new-id",
                "Talk avec replay",
                "Desc",
                List.of(User.builder().name("Jane").build()),
                "Paris",
                null,
                TalkStatus.DONE,
                Visibility.PUBLIC,
                "public",
                "2026-05-10",
                "francais",
                "Notes",
                "https://slides.com/demo",
                "https://youtube.com/watch?v=123",
                150);
        Mockito.when(service.create(Mockito.any(Talk.class))).thenReturn(created);

        String payload = "{\"title\":\"Talk avec replay\",\"description\":\"Desc\",\"office\":\"Paris\","
                + "\"status\":\"DONE\",\"visibility\":\"PUBLIC\",\"format\":\"public\","
                + "\"replay\":\"https://youtube.com/watch?v=123\",\"audience\":150}";

        given().contentType(ContentType.JSON)
                .body(payload)
                .when()
                .post("/talks")
                .then()
                .statusCode(201)
                .body("id", is("new-id"))
                .body("replay", is("https://youtube.com/watch?v=123"))
                .body("audience", is(150));

        ArgumentCaptor<Talk> captor = ArgumentCaptor.forClass(Talk.class);
        Mockito.verify(service).create(captor.capture());
        assertEquals("https://youtube.com/watch?v=123", captor.getValue().replay());
        assertEquals(150, captor.getValue().audience());
    }

    @Test
    public void testCreateRejectsUnstructuredSpeakers() throws Exception {
        // Le contrat OpenAPI annonce des objets : une chaîne doit être refusée proprement en 400,
        // pas absorbée en silence ni transformée en 500.
        String payload = "{\"title\":\"New Talk\",\"description\":\"Desc\"," + "\"speakers\":[\"Jane Doe\"]}";

        given().contentType(ContentType.JSON)
                .body(payload)
                .when()
                .post("/talks")
                .then()
                .statusCode(400);

        Mockito.verify(service, Mockito.never()).create(Mockito.any(Talk.class));
    }

    @Test
    public void testGetTalksDoesNotExposeSpeakerRoles() throws Exception {
        Talk talk = new Talk(
                        "Titre",
                        "Description",
                        List.of(User.builder()
                                .name("Jane")
                                .email("jane@zenika.com")
                                .roles(List.of(Role.ADMIN))
                                .build()),
                        null,
                        null,
                        null)
                .withId("1");
        Mockito.when(service.findPaged(new TalkSearchQuery(0, 10, null, null, null, null), false))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(Collections.singletonList(talk), 1, 0, 10, 1));

        given().when()
                .get("/talks")
                .then()
                .statusCode(200)
                .body("items[0].speakers[0].name", is("Jane"))
                .body("items[0].speakers[0].roles", is(nullValue()));
    }

    @Test
    public void testDeleteForbiddenForConsultant() {
        given().when().delete("/talks/1").then().statusCode(403);
    }

    @Test
    @TestSecurity(
            user = "admin@zenika.com",
            roles = {Role.Names.ADMIN})
    public void testDeleteAsAdmin() throws Exception {
        Mockito.when(service.delete("1")).thenReturn(true);

        given().when().delete("/talks/1").then().statusCode(204);
    }

    @Test
    @DisplayName("POST /talks/review - succès de la relecture IA par TalkReviewService - retourne HTTP 200")
    public void testReviewTalkSuccess() {
        TalkReviewRequest request = new TalkReviewRequest("Mets du Front dans ton back end", "Abstract du talk");
        TalkReviewResponse mockResponse = new TalkReviewResponse(
                List.of("Quarkus et Front-end Unis"),
                List.of("Abstract retravaillé"),
                List.of("[Titre] Très bon titre"),
                List.of("Point fort 1"));

        Mockito.when(talkReviewService.reviewTalk(Mockito.any(TalkReviewRequest.class)))
                .thenReturn(mockResponse);

        given().contentType(ContentType.JSON)
                .body(request)
                .when()
                .post("/talks/review")
                .then()
                .statusCode(200)
                .body("suggestedTitles[0]", is("Quarkus et Front-end Unis"))
                .body("suggestedAbstracts[0]", is("Abstract retravaillé"))
                .body("feedback[0]", is("[Titre] Très bon titre"))
                .body("keyImprovements[0]", is("Point fort 1"));
    }

    @Test
    @DisplayName("POST /talks/review - requête sans titre - retourne HTTP 400 Bad Request")
    public void testReviewTalkBadRequestMissingTitle() {
        given().contentType(ContentType.JSON)
                .body("{\"abstractText\":\"Abstract sans titre\"}")
                .when()
                .post("/talks/review")
                .then()
                .statusCode(400)
                .body("error", is("Le titre et l'abstract sont requis"));
    }

    @Test
    @DisplayName(
            "POST /talks/review - exception de TalkReviewService - retourne HTTP 502 Bad Gateway via ExceptionMapper")
    public void testReviewTalkServiceException() {
        TalkReviewRequest request = new TalkReviewRequest("Titre Erreur", "Abstract Erreur");

        Mockito.when(talkReviewService.reviewTalk(Mockito.any(TalkReviewRequest.class)))
                .thenThrow(new TalkReviewException());

        given().contentType(ContentType.JSON)
                .body(request)
                .when()
                .post("/talks/review")
                .then()
                .statusCode(502)
                .body("message", is(TalkReviewException.REVIEW_UNAVAILABLE_MESSAGE));
    }

    @Test
    public void testListDefault() throws Exception {
        Talk talk = new Talk("1", "Title", "Abstract");
        Mockito.when(service.findPaged(new TalkSearchQuery(0, 10, null, null, null, null), false))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(List.of(talk), 1, 0, 10, 1));

        given().when()
                .get("/talks")
                .then()
                .statusCode(200)
                .body("total", is(1))
                .body("page", is(0))
                .body("pageSize", is(10))
                .body("totalPages", is(1))
                .body("items.size()", is(1))
                .body("items[0].id", is("1"))
                .body("items[0].title", is("Title"));
    }

    @Test
    public void testListWithParams() throws Exception {
        Talk talk = new Talk("2", "Title 2", "Abstract 2");
        Mockito.when(service.findPaged(new TalkSearchQuery(2, 25, TalkStatus.PLANNED, null, null, null), true))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(List.of(talk), 55, 2, 25, 3));

        given().when()
                .get("/talks?page=2&pageSize=25&status=PLANNED&personal=true")
                .then()
                .statusCode(200)
                .body("total", is(55))
                .body("page", is(2))
                .body("pageSize", is(25))
                .body("totalPages", is(3))
                .body("items.size()", is(1))
                .body("items[0].id", is("2"));
    }

    @Test
    public void testListWithConferenceAndAcceptedStatuses() throws Exception {
        Talk talk = new Talk("done", "Title", "Abstract");
        var filters = List.of(
                new TalkFilter("conference", "oneOf", List.of("devfest")),
                new TalkFilter("status", "oneOf", List.of("ACCEPTED", "DONE")));
        Mockito.when(service.findPaged(
                        Mockito.argThat(query -> query.page() == 0
                                && query.pageSize() == 10
                                && query.status() == null
                                && query.text() == null
                                && query.office() == null
                                && query.speakerEmail() == null
                                && query.filters().criteria().equals(filters)),
                        Mockito.eq(false)))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(List.of(talk), 1, 0, 10, 1));

        given().queryParam("filters", """
                        [{"field":"conference","operator":"oneOf","values":["devfest"]},
                         {"field":"status","operator":"oneOf","values":["ACCEPTED","DONE"]}]
                        """).get("/talks").then().statusCode(200).body("items[0].id", is("done"));
        given().queryParam("filters", "not-json").get("/talks").then().statusCode(400);
    }

    @Test
    void validatesTheEncodedFilterBudgetAtTheHttpBoundary() throws Exception {
        Mockito.when(service.findPaged(Mockito.any(), Mockito.eq(false)))
                .thenReturn(new com.zenika.thezaurus.model.PagedResult<>(List.of(), 0, 0, 10, 0));
        String template = "[{\"field\":\"title\",\"operator\":\"contains\",\"values\":[\"%s\"]}]";
        String encodedEmpty =
                java.net.URLEncoder.encode(template.formatted(""), java.nio.charset.StandardCharsets.UTF_8);
        int remaining = 3900 - "filters=".length() - "&q=kube".length() - encodedEmpty.length();

        given().queryParam("filters", template.formatted("a".repeat(remaining)))
                .queryParam("q", "kube")
                .get("/talks")
                .then()
                .statusCode(200);
        given().queryParam("filters", template.formatted("a".repeat(remaining + 1)))
                .queryParam("q", "kube")
                .get("/talks")
                .then()
                .statusCode(400)
                .body("message", is("Les filtres de talks dépassent la taille autorisée"));
    }

    @Test
    void rejectsCorruptedInvalidOrOversizedFilters() {
        String valid = "{\"field\":\"replay\",\"operator\":\"missing\",\"values\":[]}";
        for (String filters : List.of(
                "null",
                "[null]",
                "[" + valid + "] true",
                "[{\"field\":\"date\",\"operator\":\"equals\",\"values\":[\"2026-02-30\"]}]",
                "[{\"field\":\"unknown\",\"operator\":\"contains\",\"values\":[\"Java\"]}]",
                "[" + String.join(",", java.util.Collections.nCopies(33, valid)) + "]")) {
            given().queryParam("filters", filters)
                    .get("/talks")
                    .then()
                    .statusCode(400)
                    .body("message", is("Filtres de talks invalides"));
        }
        var oversized = org.junit.jupiter.api.Assertions.assertThrows(
                com.zenika.thezaurus.exception.ThezaurusException.class,
                () -> new TalkResource().list(0, 10, null, false, null, null, " ".repeat(8193)));
        org.junit.jupiter.api.Assertions.assertEquals(
                jakarta.ws.rs.core.Response.Status.BAD_REQUEST, oversized.getStatus());
    }

    @Test
    void reportsUnexpectedListFailuresWithoutExposingTheCause() throws Exception {
        Mockito.when(service.findPaged(new TalkSearchQuery(0, 10, null, null, null, null), false))
                .thenThrow(new java.util.concurrent.ExecutionException(new IllegalStateException("internal detail")));

        given().get("/talks").then().statusCode(500).body("message", is("Impossible de charger la liste des talks."));
    }

    @Test
    void reportsInterruptedListRequestsAsUnavailable() throws Exception {
        Mockito.when(service.findPaged(new TalkSearchQuery(0, 10, null, null, null, null), false))
                .thenThrow(new InterruptedException("internal detail"));

        given().get("/talks")
                .then()
                .statusCode(503)
                .body("message", is("La liste des talks est temporairement indisponible."));
    }
}
