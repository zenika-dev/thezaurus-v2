package com.zenika.thezaurus.resource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zenika.thezaurus.exception.ThezaurusException;
import com.zenika.thezaurus.model.ErrorResponse;
import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilter;
import com.zenika.thezaurus.model.TalkFilterOptions;
import com.zenika.thezaurus.model.TalkFilterQuery;
import com.zenika.thezaurus.model.TalkFormat;
import com.zenika.thezaurus.model.TalkReviewRequest;
import com.zenika.thezaurus.model.TalkReviewResponse;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.resource.response.TalkResponse;
import com.zenika.thezaurus.service.TalkReviewService;
import com.zenika.thezaurus.service.TalkService;
import com.zenika.thezaurus.service.TalkVisualService;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/talks")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({Role.Names.ADMIN, Role.Names.DT, Role.Names.CONSULTANT})
public class TalkResource {

    private static final int MAX_FILTER_LENGTH = 3900;
    private static final int MAX_FILTER_CRITERIA = 32;
    private static final Logger LOG = Logger.getLogger(TalkResource.class);

    @Inject
    TalkService service;

    @Inject
    TalkReviewService talkReviewService;

    @Inject
    SecurityIdentity identity;

    @Inject
    ObjectMapper objectMapper;

    @Inject
    TalkVisualService visuals;

    @POST
    @Path("/{id}/visual")
    @Produces("image/png")
    @RunOnVirtualThread
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Visuel PNG"),
        @APIResponse(responseCode = "400", description = "Participants ou conférence invalides"),
        @APIResponse(responseCode = "404", description = "Contenu ou profil introuvable"),
        @APIResponse(responseCode = "502", description = "Échec ou indisponibilité de l’agent visuel"),
        @APIResponse(responseCode = "503", description = "Agent non configuré ou stockage indisponible")
    })
    public Response visual(@PathParam("id") String id) throws ExecutionException, InterruptedException {
        return Response.ok(visuals.generate(id), "image/png")
                .header("Content-Disposition", "attachment; filename=\"talk-visual.png\"")
                .header("Cache-Control", "no-store")
                .build();
    }

    @GET
    @APIResponse(responseCode = "200", description = "OK")
    @APIResponse(
            responseCode = "400",
            description = "Paramètres de recherche invalides",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @APIResponse(
            responseCode = "500",
            description = "Impossible de charger la liste des talks",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @APIResponse(
            responseCode = "503",
            description = "La liste des talks est temporairement indisponible",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public PagedResult<TalkResponse> list(
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("pageSize") @DefaultValue("10") int pageSize,
            @QueryParam("status") TalkStatus status,
            @QueryParam("personal") @DefaultValue("false") boolean personal,
            @QueryParam("q") @Size(max = 200) String searchQuery,
            @QueryParam("office") String office,
            @org.eclipse.microprofile.openapi.annotations.parameters.Parameter(
                            description = """
                                    URL-encoded JSON array of up to 32 criteria. Each object has a string field, \
                                    a string operator and a values array of strings. Empty values are used with present and missing. \
                                    Criteria are combined with AND; oneOf values are combined with OR. \
                                    The combined URL-encoded q and filters parameters are limited to 3900 characters, including their names. \
                                    Example: [{"field":"status","operator":"oneOf","values":["ACCEPTED","DONE"]}].\
                                    """,
                            schema =
                                    @org.eclipse.microprofile.openapi.annotations.media.Schema(
                                            maxLength = MAX_FILTER_LENGTH))
                    @QueryParam("filters")
                    String filters) {
        var filterQuery = parseFilters(filters, searchQuery);
        try {
            PagedResult<Talk> result = service.findPaged(
                    new TalkSearchQuery(page, pageSize, status, null, searchQuery, office, filterQuery), personal);
            return new PagedResult<>(
                    result.items().stream().map(this::response).toList(),
                    result.total(),
                    result.page(),
                    result.pageSize(),
                    result.totalPages());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Chargement de la liste des talks interrompu", e);
            throw new ThezaurusException(
                    "La liste des talks est temporairement indisponible.", e, Response.Status.SERVICE_UNAVAILABLE);
        } catch (ThezaurusException | WebApplicationException e) {
            throw e;
        } catch (ExecutionException | RuntimeException e) {
            LOG.error("Échec du chargement de la liste des talks", e);
            throw new ThezaurusException(
                    "Impossible de charger la liste des talks.", e, Response.Status.INTERNAL_SERVER_ERROR);
        }
    }

    private TalkFilterQuery parseFilters(String filters, String query) {
        if (filters != null && encodedSearchLength(filters, query) > MAX_FILTER_LENGTH) {
            throw new ThezaurusException(
                    "Les filtres de talks dépassent la taille autorisée", Response.Status.BAD_REQUEST);
        }
        if (filters == null || filters.isBlank()) {
            return null;
        }
        try {
            List<TalkFilter> criteria = objectMapper
                    .readerFor(new TypeReference<List<TalkFilter>>() {})
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(filters);
            if (criteria == null
                    || criteria.size() > MAX_FILTER_CRITERIA
                    || criteria.stream().anyMatch(Objects::isNull)) {
                throw new ThezaurusException("Filtres de talks invalides", Response.Status.BAD_REQUEST);
            }
            return new TalkFilterQuery(criteria);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new ThezaurusException("Filtres de talks invalides", e, Response.Status.BAD_REQUEST);
        }
    }

    private static int encodedSearchLength(String filters, String query) {
        int length = "filters=".length()
                + URLEncoder.encode(filters, StandardCharsets.UTF_8).length();
        if (query != null && !query.isBlank()) {
            length += "&q=".length()
                    + URLEncoder.encode(query, StandardCharsets.UTF_8).length();
        }
        return length;
    }

    @GET
    @Path("/filter-options")
    @APIResponse(responseCode = "200", description = "OK")
    @APIResponse(
            responseCode = "503",
            description = "Les options de filtres sont temporairement indisponibles",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public TalkFilterOptions filterOptions() throws ExecutionException, InterruptedException {
        return service.findFilterOptions();
    }

    @GET
    @Path("/{id}")
    public RestResponse<TalkResponse> get(@PathParam("id") String id) throws ExecutionException, InterruptedException {
        Talk talk = service.findById(id);
        if (talk == null) {
            return RestResponse.notFound();
        }
        return RestResponse.ok(response(talk));
    }

    @POST
    public RestResponse<TalkResponse> create(Talk talk) throws ExecutionException, InterruptedException {
        Talk created = service.create(talk);
        return RestResponse.status(RestResponse.Status.CREATED, response(created));
    }

    @PUT
    @Path("/{id}")
    public RestResponse<TalkResponse> update(@PathParam("id") String id, @Valid Talk talk)
            throws ExecutionException, InterruptedException {
        Talk existing = service.findById(id);
        if (existing == null) {
            return RestResponse.notFound();
        }
        if (!TalkService.canEdit(existing, identity)) {
            return RestResponse.status(RestResponse.Status.FORBIDDEN);
        }
        if (talk == null
                || (!TalkFormat.isSupported(talk.format())
                        && !java.util.Objects.equals(talk.format(), existing.format()))) {
            return RestResponse.status(RestResponse.Status.BAD_REQUEST);
        }
        Talk updated = service.update(id, talk);
        if (updated == null) {
            return RestResponse.notFound();
        }
        return RestResponse.ok(response(updated));
    }

    private TalkResponse response(Talk talk) {
        return new TalkResponse(talk, TalkService.canEdit(talk, identity));
    }

    @DELETE
    @Path("/{id}")
    @RolesAllowed(Role.Names.ADMIN)
    public RestResponse<Void> delete(@PathParam("id") String id) throws ExecutionException, InterruptedException {
        boolean deleted = service.delete(id);
        if (!deleted) {
            return RestResponse.notFound();
        }
        return RestResponse.noContent();
    }

    @POST
    @Path("/review")
    public RestResponse<TalkReviewResponse> review(TalkReviewRequest request) {
        if (request == null || request.title() == null) {
            throw new WebApplicationException(Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Le titre et l'abstract sont requis"))
                    .build());
        }

        TalkReviewResponse response = talkReviewService.reviewTalk(request);
        return RestResponse.ok(response);
    }
}
