package com.lumem.hgest.controllers;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDescription;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.TaskRepository;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

@RestController
@RequestMapping("api/shift/self")
@Transactional
public class SelfShiftController {

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;
    private final ShiftRepository shiftRepository;
    private final TaskRepository taskRepository;
    private final ServiceCompletionRequestRepository completionRequestRepository;

    public SelfShiftController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, ShiftRepository shiftRepository, TaskRepository taskRepository, ServiceCompletionRequestRepository completionRequestRepository) {

        this.shiftRepository = shiftRepository;
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.taskRepository = taskRepository;
        this.completionRequestRepository = completionRequestRepository;
    }

    @PostMapping("/open")
    public ResponseEntity<?> openShift(@Valid @RequestBody OpenShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();
        StoredUser userRef = storedUserRepository.getReferenceById(userId);

        if (!shiftRepository.hasNoOpenShifts(userId)){
            return ResponseEntity.status(400).body("this user already has an open shift");
        }

        if (!serviceRepository.existsById(request.serviceId()))
            return ResponseEntity.status(400).body("service not found");

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, request.serviceId()))
            return ResponseEntity.status(403).body("this user is not assigned to this service");

        if (serviceRepository.getReferenceById(request.serviceId()).isClosed()){
            return ResponseEntity.status(400).body("already closed");
        }

        Shift shift = new Shift();
        shift.setClosed(false);
        shift.setService(serviceRepository.getReferenceById(request.serviceId));
        shift.setStoredUser(userRef);
        shift.setOpenDate(request.date());
        shift.setOpenTime(request.time());
        shift.setDescription(request.description());
        shift.setSegment(request.segment());
        shift.setRegisteredOpening(Instant.now());

        shiftRepository.save(shift);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/close/{id}")
    public ResponseEntity<?> closeShift(@PathVariable("id") long id, @Valid @RequestBody CloseShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if ( !shiftRepository.existsById(id) )
            return ResponseEntity.status(400).body("no such shift found");

        Shift shift = shiftRepository.getReferenceById(id);

        if (shift.getStoredUser().getId() != userId)
            return ResponseEntity.status(400).body("invalid user");

        if (shift.isClosed())
            return ResponseEntity.status(400).body("already closed");

        shift.setClosed(true);

        shift.setCloseDate(request.date());
        shift.setCloseTime(request.time());
        shift.setRegisteredClosing(Instant.now());

        if (request.description() != null && !request.description().isBlank())
            shift.setDescription(request.description());

        LocalDateTime open = LocalDateTime.of(
                shift.getOpenDate(),
                shift.getOpenTime()
        );


        LocalDateTime close = LocalDateTime.of(
                request.date(),
                request.time()
        );

        long timeElapsed = ChronoUnit.MINUTES.between(open, close);
        shift.setTotalMinutes(timeElapsed);

        shiftRepository.save(shift);

        if (Boolean.TRUE.equals(request.requestServiceDone())){
            ServiceCompletionRequest completionRequest = new ServiceCompletionRequest();
            completionRequest.setShift(shift);
            completionRequest.setStatus(CompletionStatus.UNDER_ANALYSIS);

            completionRequestRepository.save(completionRequest);
        }

        return ResponseEntity.ok().build();
    }

    @GetMapping("/open")
    public ResponseEntity<ShiftDescription> getOpenShift(@AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        return shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId)
                .map(shift -> ResponseEntity.ok(new ShiftDescription(shift)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("")
    public Page<ShiftDescription> getShifts(@PageableDefault(size = 5) Pageable pageable, @RequestParam(required = false) Boolean closed, @AuthenticationPrincipal SecurityUser caller){

        long id = caller.getId();

        Page<Shift> shifts;

        if (closed == null){
            shifts = shiftRepository.findByStoredUserId(id,pageable);
        }
        else {
            shifts = shiftRepository.findByStoredUserIdAndClosed(id,closed,pageable);
        }

        return shifts.map(ShiftDescription::new);

    }

    @GetMapping("/total")
    public ResponseEntity<Long> getTotalMinutes(@RequestParam LocalDate start, @RequestParam LocalDate end, @AuthenticationPrincipal SecurityUser caller){

        long id = caller.getId();

        return ResponseEntity.ok(shiftRepository.sumTotalMinutesByUserInRange(id, start, end));
    }


    @PostMapping("/task/{taskId}/done")
    public ResponseEntity<?> markTaskDone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (!taskRepository.existsById(taskId))
            return ResponseEntity.status(400).body("no such task");

        Task task = taskRepository.getReferenceById(taskId);

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            return ResponseEntity.status(403).body("this user is not assigned to the service of this task");

        if (task.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        Optional<Shift> openShift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId);

        if (openShift.isEmpty())
            return ResponseEntity.status(400).body("no open shift");


        if (openShift.get().getService().getId() != task.getService().getId())
            return ResponseEntity.status(400).body("the open shift of this user is not on the service of this task");

        task.setDone(true);
        task.setCompletionShift(openShift.get());

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }


    @PostMapping("/task/{taskId}/undone")
    public ResponseEntity<?> markTaskUndone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (!taskRepository.existsById(taskId))
            return ResponseEntity.status(400).body("no such task");

        Task task = taskRepository.getReferenceById(taskId);

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            return ResponseEntity.status(403).body("this user is not assigned to the service of this task");

        if (task.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        task.setDone(false);
        task.setCompletionShift(null);

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }


    public record OpenShiftRequest(@NotNull long serviceId,@NotNull LocalDate date,@NotNull LocalTime time, String description, String segment) { }

    public record CloseShiftRequest(@NotNull LocalTime time, @NotNull LocalDate date, String description, @Nullable Boolean requestServiceDone) {


    }
}
