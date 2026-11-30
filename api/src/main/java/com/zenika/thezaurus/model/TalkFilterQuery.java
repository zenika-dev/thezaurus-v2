package com.zenika.thezaurus.model;

import java.util.List;
import java.util.function.Predicate;

/** Critères validés avec leurs prédicats compilés. */
public final class TalkFilterQuery implements Predicate<Talk> {
    private final List<TalkFilter> criteria;
    private final List<Predicate<Talk>> predicates;

    public TalkFilterQuery(List<TalkFilter> criteria) {
        this.criteria = List.copyOf(criteria);
        this.predicates = this.criteria.stream().map(TalkFilter::predicate).toList();
    }

    @Override
    public boolean test(Talk talk) {
        return predicates.stream().allMatch(predicate -> predicate.test(talk));
    }

    public List<TalkFilter> criteria() {
        return criteria;
    }
}
