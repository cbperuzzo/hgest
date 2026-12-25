package com.lumem.hgest.repository;

import com.lumem.hgest.model.service.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDate;

public interface ServiceRepository extends JpaRepository<Service,Long>, JpaSpecificationExecutor<Service> {

    Page<Service> findByTitleContainingIgnoreCase(String title, Pageable pageable);

    Page<Service> findByOs(long os, Pageable pageable);

    Page<Service> findByClosed(boolean closed, Pageable pageable);

    Page<Service> findByClosedFalse(Pageable pageable);

    Page<Service> findByClosedFalseAndTitleContainingIgnoreCase(String title, Pageable pageable);

    Page<Service> findByClosedFalseAndOs(long os, Pageable pageable);

    Page<Service> findByClosedFalseAndAssigneesId(long userId, Pageable pageable);

    Page<Service> findByClosedTrueAndAssigneesId(long userId, Pageable pageable);

    static Specification<Service> filters(String q, Boolean closed, LocalDate startDate, LocalDate endDate,
                                          LocalDate expectedStart, LocalDate expectedEnd) {
        return (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();

            if (q != null && !q.isBlank())
                predicates.add(matchesText(root, cb, q));
            if (closed != null)
                predicates.add(cb.equal(root.get("closed"), closed));
            if (startDate != null)
                predicates.add(cb.greaterThanOrEqualTo(root.get("openDate"), startDate));
            if (endDate != null)
                predicates.add(cb.lessThanOrEqualTo(root.get("openDate"), endDate));
            addExpectedRange(predicates, root, cb, expectedStart, expectedEnd);

            orderByExpectedStart(root, query, cb);
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    static Specification<Service> availableTo(long userId, String q, LocalDate expectedStart, LocalDate expectedEnd) {
        return (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            predicates.add(cb.isFalse(root.get("closed")));
            predicates.add(cb.equal(root.join("assignees").get("id"), userId));
            if (q != null && !q.isBlank())
                predicates.add(matchesText(root, cb, q));
            addExpectedRange(predicates, root, cb, expectedStart, expectedEnd);

            orderByExpectedStart(root, query, cb);
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    private static void addExpectedRange(
            java.util.List<jakarta.persistence.criteria.Predicate> predicates,
            jakarta.persistence.criteria.Root<Service> root,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            LocalDate expectedStart,
            LocalDate expectedEnd
    ) {
        if (expectedStart != null)
            predicates.add(cb.greaterThanOrEqualTo(root.get("expectedStartDate"), expectedStart));
        if (expectedEnd != null)
            predicates.add(cb.lessThanOrEqualTo(root.get("expectedStartDate"), expectedEnd));
    }

    private static void orderByExpectedStart(
            jakarta.persistence.criteria.Root<Service> root,
            jakarta.persistence.criteria.CriteriaQuery<?> query,
            jakarta.persistence.criteria.CriteriaBuilder cb
    ) {
        Class<?> type = query.getResultType();
        if (Long.class.equals(type) || long.class.equals(type))
            return;
        jakarta.persistence.criteria.Path<LocalDate> expected = root.get("expectedStartDate");
        query.orderBy(
                cb.asc(cb.selectCase().when(cb.isNull(expected), 1).otherwise(0)),
                cb.asc(expected),
                cb.desc(root.get("id"))
        );
    }

    private static jakarta.persistence.criteria.Predicate matchesText(
            jakarta.persistence.criteria.Root<Service> root,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            String q
    ) {
        String text = q.trim();
        String pattern = "%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var title = cb.like(cb.lower(root.get("title")), pattern, '\\');
        var client = cb.like(cb.lower(root.get("clientName")), pattern, '\\');
        return text.matches("\\d{1,18}")
                ? cb.or(title, client, cb.equal(root.get("os"), Long.parseLong(text)))
                : cb.or(title, client);
    }
}
