package com.orderflow.payment.repository;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.Locale;

final class PaymentSpecificationPredicates {

    private PaymentSpecificationPredicates() {
    }

    @SafeVarargs
    static Predicate likeAnyLower(CriteriaBuilder cb, String rawSearch, Expression<String>... fields) {
        String pattern = "%" + rawSearch.trim().toLowerCase(Locale.ROOT) + "%";
        Predicate[] likes = new Predicate[fields.length];
        for (int i = 0; i < fields.length; i++) {
            likes[i] = cb.like(cb.lower(cb.coalesce(fields[i], "")), pattern);
        }
        return cb.or(likes);
    }
}
