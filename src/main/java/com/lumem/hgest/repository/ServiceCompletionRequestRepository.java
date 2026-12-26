package com.lumem.hgest.repository;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ServiceCompletionRequestRepository extends JpaRepository<ServiceCompletionRequest, Long>, JpaSpecificationExecutor<ServiceCompletionRequest> {

    boolean existsByShiftServiceIdAndStatus(long serviceId, CompletionStatus status);

    @Modifying
    @Query("delete from ServiceCompletionRequest r where r.shift.id in (select s.id from Shift s where s.service.id = :serviceId)")
    void deleteByServiceId(@Param("serviceId") long serviceId);

    @Modifying
    @Query("delete from ServiceCompletionRequest r where r.shift.id = :shiftId")
    void deleteByShiftId(@Param("shiftId") long shiftId);
}
