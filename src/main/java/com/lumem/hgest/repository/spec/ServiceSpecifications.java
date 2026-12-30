package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceFilter;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;

public final class ServiceSpecifications {

    private ServiceSpecifications() { }

    public static Specification<Service> matching(ServiceFilter filter) {
        return Specification.allOf(
                text(filter.q()),
                os(filter.os()),
                closed(filter.closed()),
                from("openDate", filter.startDate()),
                to("openDate", filter.endDate())
        );
    }

    public static Specification<Service> lastMonthByDefault(ServiceFilter filter) {
        return (root, query, cb) -> {
            if (Boolean.TRUE.equals(filter.all()) || filter.startDate() != null || filter.endDate() != null)
                return null;

            DateRange range = DateRange.lastMonthByDefault(null, null);
            return cb.between(root.get("openDate"), range.start(), range.end());
        };
    }

    public static Specification<Service> assignedTo(long userId) {
        return (root, query, cb) -> cb.equal(root.join("assignees").get("id"), userId);
    }

    static Expression<String> clientName(From<?, Service> service, CriteriaBuilder cb) {
        return cb.coalesce(service.join("client", JoinType.LEFT).<String>get("name"), service.<String>get("clientName"));
    }

    private static Specification<Service> text(String q) {
        return (root, query, cb) -> {
            if (q == null || q.isBlank())
                return null;

            String text = q.trim();
            String pattern = LikePattern.contains(text);
            var byName = cb.like(cb.lower(clientName(root, cb)), pattern, LikePattern.ESCAPE);

            return text.matches("\\d{1,18}")
                    ? cb.or(byName, cb.equal(root.get("os"), Long.parseLong(text)))
                    : byName;
        };
    }

    private static Specification<Service> os(Long os) {
        return (root, query, cb) -> os == null ? null : cb.equal(root.get("os"), os);
    }

    private static Specification<Service> closed(Boolean closed) {
        return (root, query, cb) -> closed == null ? null : cb.equal(root.get("closed"), closed);
    }

    private static Specification<Service> from(String field, LocalDate date) {
        return (root, query, cb) -> date == null ? null : cb.greaterThanOrEqualTo(root.get(field), date);
    }

    private static Specification<Service> to(String field, LocalDate date) {
        return (root, query, cb) -> date == null ? null : cb.lessThanOrEqualTo(root.get(field), date);
    }
}
