package com.lumem.hgest.repository;

import com.lumem.hgest.model.shift.Shift;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

@Component
public class ShiftTotals {

    private final EntityManager entityManager;

    public ShiftTotals(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public long minutes(Specification<Shift> spec) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createQuery(Long.class);
        var shift = query.from(Shift.class);

        query.select(cb.coalesce(cb.sum(shift.<Long>get("totalMinutes")), 0L));

        var where = spec.toPredicate(shift, query, cb);
        if (where != null)
            query.where(where);

        return entityManager.createQuery(query).getSingleResult();
    }
}
