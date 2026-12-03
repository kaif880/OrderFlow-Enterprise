package com.orderflow.order.repository;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.Arrays;

/**
 * Package-private JPA Criteria helpers preventing untyped NULL JDBC parameter errors on PostgreSQL.
 */
final class OrderSpecificationPredicates {

    private OrderSpecificationPredicates() {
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
