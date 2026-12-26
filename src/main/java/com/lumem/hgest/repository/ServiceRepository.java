package com.lumem.hgest.repository;

import com.lumem.hgest.model.service.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ServiceRepository extends JpaRepository<Service,Long>, JpaSpecificationExecutor<Service> {

    @Override
    @EntityGraph(attributePaths = {"client", "clientAddress"})
    Page<Service> findAll(Specification<Service> spec, Pageable pageable);

    boolean existsByClientId(long clientId);

    boolean existsByClientAddressId(long clientAddressId);
}
