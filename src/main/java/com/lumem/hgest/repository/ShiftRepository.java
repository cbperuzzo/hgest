package com.lumem.hgest.repository;

import com.lumem.hgest.model.shift.Shift;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ShiftRepository extends JpaRepository<Shift, Long>, JpaSpecificationExecutor<Shift> {

    @Override
    @EntityGraph(attributePaths = {"storedUser", "service", "service.bundle", "service.bundle.client"})
    Page<Shift> findAll(Specification<Shift> spec, Pageable pageable);

    @Query("""
       SELECT CASE WHEN COUNT(s) = 0 THEN true ELSE false END
       FROM Shift s
       WHERE s.storedUser.id = :userId
         AND s.closed = false
       """)
    boolean hasNoOpenShifts(@Param("userId") Long userId);

    Optional<Shift> findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(long storedUserId);

    @Query("""
           SELECT COALESCE(SUM(s.totalMinutes), 0)
           FROM Shift s
           WHERE s.storedUser.id = :userId
           AND s.openDate BETWEEN :start AND :end
           """)
    Long sumTotalMinutesByUserInRange(
            @Param("userId") Long userId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end
    );

    boolean existsByStoredUserIdAndServiceIdAndClosedFalse(long userId, long serviceId);

    List<Shift> findByServiceId(long serviceId);

    List<Shift> findByImageSourceIsNotNull();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Shift s where s.id = :id")
    Optional<Shift> findForUpdate(@Param("id") long id);

    @Query("""
           SELECT COALESCE(SUM(s.totalMinutes), 0)
           FROM Shift s
           WHERE s.service.id = :serviceId
           """)
    Long sumTotalMinutesByService(@Param("serviceId") Long serviceId);

    @Query("""
           SELECT COALESCE(SUM(s.totalMinutes), 0)
           FROM Shift s
           WHERE s.service.id = :serviceId
           AND s.openDate BETWEEN :start AND :end
           """)
    Long sumTotalMinutesByServiceInRange(
            @Param("serviceId") Long serviceId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end
    );
}
