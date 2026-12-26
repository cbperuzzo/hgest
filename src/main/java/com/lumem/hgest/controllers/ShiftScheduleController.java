package com.lumem.hgest.controllers;

import com.lumem.hgest.model.schedule.ShiftSchedule;
import com.lumem.hgest.model.schedule.ShiftScheduleDTO;
import com.lumem.hgest.model.schedule.ShiftScheduleFilter;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftScheduleRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.spec.ShiftScheduleSpecifications;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("api/schedule")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ShiftScheduleController {

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final ShiftScheduleRepository scheduleRepository;
    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;

    public ShiftScheduleController(ShiftScheduleRepository scheduleRepository, ServiceRepository serviceRepository, StoredUserRepository storedUserRepository) {
        this.scheduleRepository = scheduleRepository;
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @GetMapping("")
    public Page<ShiftScheduleDTO> list(ShiftScheduleFilter filter, @PageableDefault(size = 20, sort = {"startAt", "id"}) Pageable pageable) {

        return scheduleRepository
                .findAll(ShiftScheduleSpecifications.matching(filter), pageable)
                .map(ShiftScheduleDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public ShiftScheduleDTO getById(@PathVariable long id) {

        return new ShiftScheduleDTO(find(id));
    }

    @PostMapping("/create")
    public ShiftScheduleDTO create(@Valid @RequestBody CreateScheduleRequest request) {

        Service service = serviceRepository.findById(request.serviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));

        StoredUser user = storedUserRepository.findForUpdate(request.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.USER_NOT_FOUND));

        if (!user.isActive())
            throw new ApiException(ErrorCode.USER_INACTIVE, "inactive user: " + user.getUserName());

        if (!storedUserRepository.existsByIdAndAssignedServicesId(user.getId(), service.getId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        ShiftSchedule schedule = new ShiftSchedule(service, user);
        applyPeriod(schedule, request.startDate(), request.startTime(), request.endDate(), request.endTime());

        return new ShiftScheduleDTO(scheduleRepository.save(schedule));
    }

    @PostMapping("/update/{id}")
    public ShiftScheduleDTO update(@PathVariable long id, @Valid @RequestBody UpdateScheduleRequest request) {

        ShiftSchedule schedule = find(id);
        storedUserRepository.findForUpdate(schedule.getUser().getId());

        applyPeriod(schedule, request.startDate(), request.startTime(), request.endDate(), request.endTime());

        return new ShiftScheduleDTO(scheduleRepository.save(schedule));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable long id) {

        scheduleRepository.delete(find(id));

        return ResponseEntity.noContent().build();
    }

    private void applyPeriod(ShiftSchedule schedule, LocalDate startDate, LocalTime startTime, LocalDate endDate, LocalTime endTime) {

        if (schedule.getService().isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        LocalDateTime start = LocalDateTime.of(startDate, startTime);
        LocalDateTime end = LocalDateTime.of(endDate, endTime);

        if (!end.isAfter(start))
            throw new ApiException(ErrorCode.INVALID_SCHEDULE_PERIOD);

        scheduleRepository
                .findAll(ShiftScheduleSpecifications.ownedBy(schedule.getUser().getId())
                        .and(ShiftScheduleSpecifications.otherThan(schedule.getId()))
                        .and(ShiftScheduleSpecifications.overlapping(start, end)),
                        PageRequest.of(0, 1, Sort.by("startAt")))
                .stream()
                .findFirst()
                .ifPresent(other -> {
                    throw new ApiException(ErrorCode.SCHEDULE_OVERLAP, "the user is already scheduled in this period: OS %d, %s - %s".formatted(
                            other.getService().getOs(), MOMENT.format(other.getStartAt()), MOMENT.format(other.getEndAt())));
                });

        schedule.setPeriod(start, end);
    }

    private ShiftSchedule find(long id) {
        return scheduleRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SCHEDULE_NOT_FOUND));
    }

    public record CreateScheduleRequest(
            @NotNull Long serviceId,
            @NotNull Long userId,
            @NotNull LocalDate startDate,
            @NotNull LocalTime startTime,
            @NotNull LocalDate endDate,
            @NotNull LocalTime endTime
    ) { }

    public record UpdateScheduleRequest(
            @NotNull LocalDate startDate,
            @NotNull LocalTime startTime,
            @NotNull LocalDate endDate,
            @NotNull LocalTime endTime
    ) { }
}
