package com.orderflow.inventory.repository;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.Arrays;

/**
 * Package-private JPA Criteria helpers eliminating untyped NULL SQL parameter bindings on PostgreSQL.
 */
final class SpecificationPredicates {

    private SpecificationPredicates() {
    }

    @SafeVarargs
    static Predicate likeAnyLower(
            CriteriaBuilder cb,
            String likePattern,
            Expression<String>... fields
    ) {
        Predicate[] clauses = Arrays.stream(fields)
                .map(expr -> cb.like(cb.lower(expr), likePattern))
                .toArray(Predicate[]::new);
        return cb.or(clauses);
    }
}
