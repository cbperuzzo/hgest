package com.lumem.hgest.repository;

import com.lumem.hgest.model.service.Service;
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

import java.util.List;
import java.util.Optional;

public interface ServiceRepository extends JpaRepository<Service,Long>, JpaSpecificationExecutor<Service> {

    @Override
    @EntityGraph(attributePaths = {"bundle", "bundle.client", "bundle.clientAddress"})
    Page<Service> findAll(Specification<Service> spec, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from service s where s.id = :id")
    Optional<Service> findForUpdate(@Param("id") long id);

    List<Service> findByBundleIdAndClosedFalseOrderBySerialNumber(long bundleId);

    boolean existsByBundleId(long bundleId);

    boolean existsByBundleIdAndSerialNumberAndIdNot(long bundleId, int serialNumber, long id);

    @Query("select max(s.serialNumber) from service s where s.bundle.id = :bundleId")
    int findLastSerial(@Param("bundleId") long bundleId);
}
