package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientDocument;
import com.lumem.hgest.model.client.ClientFilter;
import org.springframework.data.jpa.domain.Specification;

public final class ClientSpecifications {

    private ClientSpecifications() { }

    public static Specification<Client> matching(ClientFilter filter) {
        return text(filter.q());
    }

    private static Specification<Client> text(String q) {
        return (root, query, cb) -> {
            if (q == null || q.isBlank())
                return null;

            var name = cb.like(cb.lower(root.get("name")), LikePattern.contains(q.trim()), LikePattern.ESCAPE);
            String document = ClientDocument.normalize(q);

            return document != null && document.matches("[0-9A-Z]*[0-9][0-9A-Z]*")
                    ? cb.or(name, cb.like(root.get("document"), document + "%"))
                    : name;
        };
    }
}
