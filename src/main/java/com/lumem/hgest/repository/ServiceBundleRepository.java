package com.lumem.hgest.repository;

import com.lumem.hgest.model.bundle.ServiceBundle;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ServiceBundleRepository extends JpaRepository<ServiceBundle, Long>, JpaSpecificationExecutor<ServiceBundle> {

    @Override
    @EntityGraph(attributePaths = {"client", "clientAddress"})
    Page<ServiceBundle> findAll(Specification<ServiceBundle> spec, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ServiceBundle b where b.id = :id")
    Optional<ServiceBundle> findForUpdate(@Param("id") long id);

    boolean existsBySerialNumberAndIdNot(int serialNumber, long id);

    boolean existsByClientId(long clientId);

    boolean existsByClientAddressId(long clientAddressId);
}
