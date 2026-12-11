package com.lumem.hgest.repository;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;

public interface ServiceCompletionRequestRepository extends JpaRepository<ServiceCompletionRequest, Long> {

    boolean existsByShiftServiceIdAndStatusIn(long serviceId, Collection<CompletionStatus> statuses);

    Page<ServiceCompletionRequest> findByStatus(CompletionStatus status, Pageable pageable);

    Page<ServiceCompletionRequest> findByShiftServiceId(long serviceId, Pageable pageable);

    Page<ServiceCompletionRequest> findByShiftServiceIdAndStatus(long serviceId, CompletionStatus status, Pageable pageable);

    @Modifying
    @Query("delete from ServiceCompletionRequest r where r.shift.id in (select s.id from Shift s where s.service.id = :serviceId)")
    void deleteByServiceId(@Param("serviceId") long serviceId);

    @Modifying
    @Query("delete from ServiceCompletionRequest r where r.shift.id = :shiftId")
    void deleteByShiftId(@Param("shiftId") long shiftId);
}
