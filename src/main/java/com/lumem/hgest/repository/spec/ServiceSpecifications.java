package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.bundle.ServiceBundle;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceFilter;
import jakarta.persistence.criteria.Path;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ServiceSpecifications {

    private static final Pattern CODE = Pattern.compile("(\\d{1,5})(?:-(\\d{1,3}))?");

    private ServiceSpecifications() { }

    public static Specification<Service> matching(ServiceFilter filter) {
        return Specification.allOf(
                text(filter.q()),
                bundle(filter.bundleId()),
                bundleSerial(filter.bundleSerial()),
                serialNumber(filter.serialNumber()),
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

    private static Specification<Service> text(String q) {
        return (root, query, cb) -> {
            if (q == null || q.isBlank())
                return null;

            String text = q.trim();
            String pattern = LikePattern.contains(text);
            Path<ServiceBundle> bundle = root.get("bundle");
            var byText = cb.or(
                    cb.like(cb.lower(bundle.get("client").get("name")), pattern, LikePattern.ESCAPE),
                    cb.like(cb.lower(root.get("description")), pattern, LikePattern.ESCAPE));

            Matcher code = CODE.matcher(text);

            if (!code.matches())
                return byText;

            var byBundle = cb.equal(bundle.get("serialNumber"), Integer.parseInt(code.group(1)));

            return cb.or(byText, code.group(2) == null
                    ? byBundle
                    : cb.and(byBundle, cb.equal(root.get("serialNumber"), Integer.parseInt(code.group(2)))));
        };
    }

    private static Specification<Service> bundle(Long bundleId) {
        return (root, query, cb) -> bundleId == null ? null : cb.equal(root.get("bundle").get("id"), bundleId);
    }

    private static Specification<Service> bundleSerial(Integer serialNumber) {
        return (root, query, cb) -> serialNumber == null ? null : cb.equal(root.get("bundle").get("serialNumber"), serialNumber);
    }

    private static Specification<Service> serialNumber(Integer serialNumber) {
        return (root, query, cb) -> serialNumber == null ? null : cb.equal(root.get("serialNumber"), serialNumber);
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
