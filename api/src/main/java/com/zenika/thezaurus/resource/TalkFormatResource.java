package com.zenika.thezaurus.resource;

import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.model.TalkFormat;
import com.zenika.thezaurus.model.TalkFormat.Scope;
import com.zenika.thezaurus.repository.TalkFormatRepository;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.concurrent.ExecutionException;
import org.jboss.resteasy.reactive.RestResponse;

@Path("/talk-formats")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({Role.Names.ADMIN, Role.Names.DT, Role.Names.CONSULTANT})
public class TalkFormatResource {
    @Inject
    TalkFormatRepository formats;

    public record Draft(String label, Scope scope, boolean archived) {}

    public record FormatState(@NotNull Boolean archived) {}

    public record Entry(TalkFormat format, long talkCount) {}

    @GET
    public List<TalkFormat> list() throws ExecutionException, InterruptedException {
        return formats.findAll();
    }

    @GET
    @Path("/usage")
    @RolesAllowed(Role.Names.ADMIN)
    public List<Entry> usage() throws ExecutionException, InterruptedException {
        var counts = formats.counts();
        return formats.findAll().stream()
                .map(format -> new Entry(format, counts.getOrDefault(format.id(), 0L)))
                .toList();
    }

    @POST
    @RolesAllowed(Role.Names.ADMIN)
    public RestResponse<TalkFormat> create(@NotNull Draft draft) throws ExecutionException, InterruptedException {
        return RestResponse.status(
                RestResponse.Status.CREATED, formats.save(null, draft.label(), draft.scope(), false));
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed(Role.Names.ADMIN)
    public TalkFormat update(@PathParam("id") String id, @NotNull Draft draft)
            throws ExecutionException, InterruptedException {
        return formats.save(id, draft.label(), draft.scope(), draft.archived());
    }

    @PUT
    @Path("/{id}/state")
    @RolesAllowed(Role.Names.ADMIN)
    public TalkFormat updateState(@PathParam("id") String id, @Valid @NotNull FormatState state)
            throws ExecutionException, InterruptedException {
        return formats.setArchived(id, state.archived());
    }
}
