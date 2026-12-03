package com.zenika.thezaurus.service;

import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.repository.ConferenceRepository;
import com.zenika.thezaurus.repository.TalkRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.concurrent.ExecutionException;

@ApplicationScoped
public class ConferenceService {

    @Inject
    ConferenceRepository repository;

    @Inject
    TalkRepository talks;

    public List<Conference> findAll() throws ExecutionException, InterruptedException {
        return repository.findAll();
    }

    public Conference findById(String id) throws ExecutionException, InterruptedException {
        return repository.findById(id);
    }

    public Conference create(Conference conference) throws ExecutionException, InterruptedException {
        Conference created = repository.create(conference);
        talks.invalidateConferenceSearch(created.id());
        return created;
    }

    public Conference update(String id, Conference conference) throws ExecutionException, InterruptedException {
        Conference existing = repository.findById(id);
        if (existing == null) {
            return null;
        }
        Conference updated = repository.update(id, conference);
        talks.invalidateConferenceSearch(id);
        return updated;
    }

    public Conference configureFormats(String id, List<String> selection, String reservedLabel)
            throws ExecutionException, InterruptedException {
        return repository.configureFormats(id, selection, reservedLabel);
    }

    public boolean delete(String id) throws ExecutionException, InterruptedException {
        Conference existing = repository.findById(id);
        if (existing == null) {
            return false;
        }
        repository.delete(id);
        talks.invalidateRemovedConferenceSearch(id);
        return true;
    }
}
