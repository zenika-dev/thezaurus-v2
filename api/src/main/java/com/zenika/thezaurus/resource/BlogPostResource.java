package com.zenika.thezaurus.resource;

import com.zenika.thezaurus.model.BlogPost;
import com.zenika.thezaurus.model.BlogPostStatus;
import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.service.BlogPostService;
import com.zenika.thezaurus.service.BlogPostVisualService;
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
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.concurrent.ExecutionException;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/blog-posts")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({Role.Names.ADMIN, Role.Names.DT, Role.Names.CONSULTANT})
public class BlogPostResource {

    @Inject
    BlogPostService service;

    @Inject
    BlogPostVisualService visuals;

    @POST
    @Path("/{id}/visual")
    @Produces("image/png")
    @RunOnVirtualThread
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Visuel PNG"),
        @APIResponse(responseCode = "400", description = "Auteurs invalides"),
        @APIResponse(responseCode = "404", description = "Article introuvable"),
        @APIResponse(responseCode = "502", description = "Échec ou indisponibilité de l’agent visuel"),
        @APIResponse(responseCode = "503", description = "Agent non configuré ou stockage indisponible")
    })
    public Response visual(@PathParam("id") String id) throws ExecutionException, InterruptedException {
        return Response.ok(visuals.generate(id), "image/png")
                .header("Content-Disposition", "attachment; filename=\"blog-post-visual.png\"")
                .header("Cache-Control", "no-store")
                .build();
    }

    @GET
    public PagedResult<BlogPost> list(
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("pageSize") @DefaultValue("10") int pageSize,
            @QueryParam("status") BlogPostStatus status,
            @QueryParam("personal") @DefaultValue("false") boolean personal,
            @QueryParam("q") @Size(max = 200) String searchQuery,
            @QueryParam("office") String office)
            throws ExecutionException, InterruptedException {
        return service.findPaged(page, pageSize, status, personal, searchQuery, office);
    }

    @GET
    @Path("/{id}")
    public RestResponse<BlogPost> get(@PathParam("id") String id) throws ExecutionException, InterruptedException {
        BlogPost blogPost = service.findById(id);
        if (blogPost == null) {
            return RestResponse.notFound();
        }
        return RestResponse.ok(blogPost);
    }

    @POST
    public RestResponse<BlogPost> create(@Valid BlogPost blogPost) throws ExecutionException, InterruptedException {
        BlogPost created = service.create(blogPost);
        return RestResponse.status(RestResponse.Status.CREATED, created);
    }

    @PUT
    @Path("/{id}")
    public RestResponse<BlogPost> update(@PathParam("id") String id, @Valid BlogPost blogPost)
            throws ExecutionException, InterruptedException {
        BlogPost updated = service.update(id, blogPost);
        if (updated == null) {
            return RestResponse.notFound();
        }
        return RestResponse.ok(updated);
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
}
