package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.storage.PhotoStorage;
import com.lumem.hgest.web.AfterCommit;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/service")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ServiceController {

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;
    private final ShiftRepository shiftRepository;
    private final ServiceCompletionRequestRepository completionRequestRepository;
    private final PhotoStorage photoStorage;

    public ServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, ShiftRepository shiftRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.shiftRepository = shiftRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
    }

    @PostMapping("/open")
    public ServiceDTO openService(@Valid @RequestBody OpenServiceRequest request){
        Service service = new Service(request.title());
        service.setOpenDate(LocalDate.now());
        service.setOpenTime(LocalTime.now());
        service.setDescription(request.description());
        service.setClosed(false);
        service.setOs(request.os);
        service.setExpectedStartDate(request.expectedStartDate());
        service.setAddress(request.address() == null ? null : request.address().toAddress());
        service.setClientName(blankToNull(request.clientName()));

        return new ServiceDTO(serviceRepository.save(service));
    }

    @PostMapping("/close/{id}")
    public ResponseEntity<?> closeService(@PathVariable("id") Long id){

        Service service = find(id);

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        service.setClosed(true);
        service.setCloseTime(LocalTime.now());
        service.setCloseDate(LocalDate.now());

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/reopen/{id}")
    public ServiceDTO reopenService(@PathVariable("id") Long id){

        Service service = find(id);

        if (!service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_NOT_CLOSED);

        service.setClosed(false);
        service.setCloseDate(null);
        service.setCloseTime(null);

        return new ServiceDTO(serviceRepository.save(service));
    }

    @PostMapping("/update/{id}")
    public ServiceDTO update(
            @PathVariable Long id,
            @Valid @RequestBody UpdateServiceRequest request
    ){

        Service service = find(id);

        if (request.title() != null && !request.title().isEmpty())
            service.setTitle(request.title());

        if (request.description() != null && !request.description.isEmpty())
            service.setDescription(request.description());

        if (request.os() != null)
            service.setOs(request.os());

        if (request.expectedStartDate() != null)
            service.setExpectedStartDate(request.expectedStartDate());

        if (request.address() != null)
            service.setAddress(request.address().toAddress());

        if (request.clientName() != null && !request.clientName().isBlank())
            service.setClientName(request.clientName().trim());

        return new ServiceDTO(serviceRepository.save(service));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") Long id){

        Service service = find(id);
        List<Shift> shifts = shiftRepository.findByServiceId(id);
        List<String> photos = shifts.stream().map(Shift::getImageSource).filter(Objects::nonNull).toList();

        completionRequestRepository.deleteByServiceId(id);
        service.getTasks().clear();
        serviceRepository.flush();

        service.getShifts().clear();
        shiftRepository.deleteAll(shifts);
        serviceRepository.flush();

        service.getAssignees().clear();
        serviceRepository.delete(service);

        AfterCommit.run(() -> photos.forEach(photoStorage::deleteQuietly));

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/search")
    public Page<ServiceDTO> getByTitle(
            @RequestParam String title,
            @PageableDefault(size = 5) Pageable pageable
    ){

        return serviceRepository
                .findByTitleContainingIgnoreCase(title, pageable)
                .map(ServiceDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public ServiceDTO getById(@PathVariable Long id){

        return new ServiceDTO(find(id));
    }

    @GetMapping("/by-os")
    public Page<ServiceDTO> getByOs(
            @RequestParam long os,
            @PageableDefault(size = 5) Pageable pageable
    ){

        return serviceRepository
                .findByOs(os, pageable)
                .map(ServiceDTO::new);
    }

    @GetMapping("")
    public Page<ServiceDTO> getAll(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean closed,
            @RequestParam(required = false) LocalDate startDate,
            @RequestParam(required = false) LocalDate endDate,
            @RequestParam(required = false) LocalDate expectedStart,
            @RequestParam(required = false) LocalDate expectedEnd,
            @RequestParam(defaultValue = "false") boolean all,
            @PageableDefault(size = 5) Pageable pageable
    ){
        if (!all && startDate == null && endDate == null){
            startDate = LocalDate.now().minusMonths(1);
            endDate = LocalDate.now();
        }

        return serviceRepository
                .findAll(ServiceRepository.filters(q, closed, startDate, endDate, expectedStart, expectedEnd), pageable)
                .map(ServiceDTO::new);
    }

    @PostMapping("/assign/{id}")
    public ResponseEntity<?> assign(@PathVariable("id") Long id, @Valid @RequestBody AssignUsersRequest request){

        Service service = find(id);

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        List<StoredUser> found = findUsers(request.userIds());

        String inactive = found.stream()
                .filter(user -> !user.isActive())
                .map(StoredUser::getUserName)
                .collect(Collectors.joining(", "));

        if (!inactive.isEmpty())
            throw new ApiException(ErrorCode.USER_INACTIVE, "inactive user: " + inactive);

        // Service owns the join table, so the write has to go through this side;
        // the Set drops anyone already assigned
        service.getAssignees().addAll(found);

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/unassign/{id}")
    public ResponseEntity<?> unassign(@PathVariable("id") Long id, @Valid @RequestBody AssignUsersRequest request){

        Service service = find(id);
        List<StoredUser> found = findUsers(request.userIds());

        String working = found.stream()
                .filter(user -> shiftRepository.existsByStoredUserIdAndServiceIdAndClosedFalse(user.getId(), service.getId()))
                .map(StoredUser::getUserName)
                .collect(Collectors.joining(", "));

        if (!working.isEmpty())
            throw new ApiException(ErrorCode.USER_HAS_OPEN_SHIFT, "these users have an open shift on this service: " + working);

        found.forEach(service.getAssignees()::remove);

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    private Service find(Long id){
        return serviceRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));
    }

    private List<StoredUser> findUsers(List<Long> userIds){

        if (userIds == null || userIds.isEmpty())
            throw new ApiException(ErrorCode.NO_USERS);

        // findAllById rejects a null element outright, so catch it here as a 400
        if (userIds.contains(null))
            throw new ApiException(ErrorCode.INVALID_ID, "user ids cannot be null");

        List<Long> wanted = userIds.stream().distinct().toList();

        List<StoredUser> found = storedUserRepository.findAllById(wanted);

        if (found.size() != wanted.size()){
            Set<Long> foundIds = found.stream().map(StoredUser::getId).collect(Collectors.toSet());

            throw new ApiException(ErrorCode.USER_NOT_FOUND, "no such user: " + wanted.stream()
                    .filter(wantedId -> !foundIds.contains(wantedId))
                    .map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }

        return found;
    }

    private static String blankToNull(String s){
        return s == null || s.isBlank() ? null : s.trim();
    }

    public record OpenServiceRequest(
            @NotNull String title,
            String description,
            @NotNull Long os,
            @Nullable LocalDate expectedStartDate,
            @Nullable @Valid AddressDTO address,
            @Nullable @Size(max = 255) String clientName
    ) {}

    public record AssignUsersRequest(@NotNull List<Long> userIds) {}

    public record UpdateServiceRequest(
            @Nullable String title,
            @Nullable String description,
            @Nullable Long os,
            @Nullable LocalDate expectedStartDate,
            @Nullable @Valid AddressDTO address,
            @Nullable @Size(max = 255) String clientName
    ) {}

}
