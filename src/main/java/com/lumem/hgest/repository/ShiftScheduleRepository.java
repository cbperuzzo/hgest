package com.lumem.hgest.repository;

import com.lumem.hgest.model.schedule.ShiftSchedule;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;

public interface ShiftScheduleRepository extends JpaRepository<ShiftSchedule, Long>, JpaSpecificationExecutor<ShiftSchedule> {

    @Override
    @EntityGraph(attributePaths = {"user", "service", "service.client", "service.clientAddress"})
    Page<ShiftSchedule> findAll(Specification<ShiftSchedule> spec, Pageable pageable);

    @Modifying
    @Query("delete from ShiftSchedule s where s.service.id = :serviceId")
    void deleteByServiceId(@Param("serviceId") long serviceId);

    @Modifying
    @Query("""
           delete from ShiftSchedule s
           where s.service.id = :serviceId
           and s.user.id in :userIds
           and s.endAt > :moment
           """)
    void deleteEndingAfter(
            @Param("serviceId") long serviceId,
            @Param("userIds") Collection<Long> userIds,
            @Param("moment") LocalDateTime moment
    );
}
