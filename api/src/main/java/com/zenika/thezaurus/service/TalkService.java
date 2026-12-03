package com.zenika.thezaurus.service;

import com.zenika.thezaurus.model.PagedResult;
import com.zenika.thezaurus.model.Role;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkFilterOptions;
import com.zenika.thezaurus.model.TalkSearchQuery;
import com.zenika.thezaurus.model.TemplateContextPage;
import com.zenika.thezaurus.repository.IndexedTalkSearch;
import com.zenika.thezaurus.repository.TalkRepository;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;

@ApplicationScoped
public class TalkService {

    @Inject
    TalkRepository repository;

    @Inject
    IndexedTalkSearch search;

    @Inject
    SecurityIdentity identity;

    public List<Talk> findAll() throws ExecutionException, InterruptedException {
        return repository.findAll();
    }

    public TemplateContextPage findContextOptions(String cursor) throws ExecutionException, InterruptedException {
        return repository.findContextOptions(cursor);
    }

    public PagedResult<Talk> findPaged(TalkSearchQuery request, boolean personal)
            throws ExecutionException, InterruptedException {
        var criteria = request.withSpeakerEmail(personal ? getCurrentUserEmail(identity) : null);
        var indexed = search.find(criteria);
        return indexed.isPresent() ? indexed.get() : repository.findPaged(criteria);
    }

    public TalkFilterOptions findFilterOptions() throws ExecutionException, InterruptedException {
        var indexed = search.findFilterOptions();
        return indexed.isPresent() ? indexed.get() : repository.findFilterOptions();
    }

    public Talk findById(String id) throws ExecutionException, InterruptedException {
        return repository.findById(id);
    }

    public Talk create(Talk talk) throws ExecutionException, InterruptedException {
        return repository.create(talk);
    }

    public Talk update(String id, Talk talk) throws ExecutionException, InterruptedException {
        Talk existing = repository.findById(id);
        if (existing == null) {
            return null;
        }
        return repository.update(id, talk, editPermission(identity));
    }

    public boolean delete(String id) throws ExecutionException, InterruptedException {
        Talk existing = repository.findById(id);
        if (existing == null) {
            return false;
        }
        repository.delete(id);
        return true;
    }

    private static String getCurrentUserEmail(SecurityIdentity identity) {
        if (identity == null || identity.getPrincipal() == null) {
            return null;
        }
        String name = identity.getPrincipal().getName();
        return (name == null || name.isBlank()) ? null : name.trim();
    }

    public static boolean canEdit(Talk talk, SecurityIdentity identity) {
        return editPermission(identity).test(talk);
    }

    private static Predicate<Talk> editPermission(SecurityIdentity identity) {
        if (identity == null) {
            return talk -> false;
        }
        boolean privileged = identity.hasRole(Role.Names.ADMIN) || identity.hasRole(Role.Names.DT);
        String email = identity.hasRole(Role.Names.CONSULTANT) ? getCurrentUserEmail(identity) : null;
        return talk -> talk.canBeEditedBy(email, privileged);
    }
}
