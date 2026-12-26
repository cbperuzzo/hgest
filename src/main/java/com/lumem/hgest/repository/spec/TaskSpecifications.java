package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskFilter;
import org.springframework.data.jpa.domain.Specification;

public final class TaskSpecifications {

    private TaskSpecifications() { }

    public static Specification<Task> matching(TaskFilter filter) {
        return Specification.allOf(service(filter.serviceId()), done(filter.done()));
    }

    private static Specification<Task> service(Long serviceId) {
        return (root, query, cb) -> serviceId == null ? null : cb.equal(root.get("service").get("id"), serviceId);
    }

    private static Specification<Task> done(Boolean done) {
        return (root, query, cb) -> done == null ? null : cb.equal(root.get("done"), done);
    }
}
