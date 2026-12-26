package com.lumem.hgest.controllers;

import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientAddress;
import com.lumem.hgest.model.client.ClientRegistry;
import com.lumem.hgest.model.client.ClientRequest;
import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.model.service.ServiceFilter;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftPhoto;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.ShiftScheduleRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.spec.ServiceSpecifications;
import com.lumem.hgest.storage.PhotoStorage;
import com.lumem.hgest.web.AfterCommit;
import com.lumem.hgest.web.LocalClock;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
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
    private final ClientRegistry clientRegistry;
    private final ShiftScheduleRepository scheduleRepository;
    private final LocalClock clock;

    public ServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, ShiftRepository shiftRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage, ClientRegistry clientRegistry, ShiftScheduleRepository scheduleRepository, LocalClock clock) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.shiftRepository = shiftRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
        this.clientRegistry = clientRegistry;
        this.scheduleRepository = scheduleRepository;
        this.clock = clock;
    }

    @PostMapping("/open")
    public ServiceDTO openService(@Valid @RequestBody OpenServiceRequest request){
        Service service = new Service();
        service.setOpenDate(LocalDate.now());
        service.setOpenTime(LocalTime.now());
        service.setClosed(false);
        service.setOs(request.os);
        applyExpectedPeriod(service, request.expectedStartDate(), request.expectedStartTime(), request.expectedEndDate(), request.expectedEndTime());
        applyClient(service, request.client());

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

        if (request.os() != null)
            service.setOs(request.os());

        if (Boolean.TRUE.equals(request.replaceExpectedPeriod())) {
            service.setExpectedStartDate(null);
            service.setExpectedStartTime(null);
            service.setExpectedEndDate(null);
            service.setExpectedEndTime(null);
        }

        applyExpectedPeriod(service, request.expectedStartDate(), request.expectedStartTime(), request.expectedEndDate(), request.expectedEndTime());
        applyClient(service, request.client());

        return new ServiceDTO(serviceRepository.save(service));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") Long id){

        Service service = find(id);
        List<Shift> shifts = shiftRepository.findByServiceId(id);
        List<String> photos = shifts.stream()
                .flatMap(shift -> shift.getPhotos().stream())
                .map(ShiftPhoto::getStorageKey)
                .toList();

        scheduleRepository.deleteByServiceId(id);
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

    @GetMapping("/{id:\\d+}")
    public ServiceDTO getById(@PathVariable Long id){

        return new ServiceDTO(find(id));
    }

    @GetMapping("")
    public Page<ServiceDTO> list(ServiceFilter filter, @PageableDefault(size = 5) Pageable pageable){

        return serviceRepository
                .findAll(ServiceSpecifications.matching(filter)
                        .and(ServiceSpecifications.lastMonthByDefault(filter)), pageable)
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
        scheduleRepository.deleteEndingAfter(service.getId(), found.stream().map(StoredUser::getId).toList(), clock.now());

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

    private static void applyExpectedPeriod(
            Service service,
            @Nullable LocalDate startDate,
            @Nullable LocalTime startTime,
            @Nullable LocalDate endDate,
            @Nullable LocalTime endTime
    ){

        if (startDate != null) service.setExpectedStartDate(startDate);
        if (startTime != null) service.setExpectedStartTime(startTime);
        if (endDate != null) service.setExpectedEndDate(endDate);
        if (endTime != null) service.setExpectedEndTime(endTime);

        if (!hasValidExpectedPeriod(service))
            throw new ApiException(ErrorCode.INVALID_EXPECTED_PERIOD);
    }

    private static boolean hasValidExpectedPeriod(Service service){

        LocalDate startDate = service.getExpectedStartDate();
        LocalTime startTime = service.getExpectedStartTime();
        LocalDate endDate = service.getExpectedEndDate();
        LocalTime endTime = service.getExpectedEndTime();

        if (startDate == null)
            return startTime == null && endDate == null && endTime == null;

        if (endDate == null)
            return endTime == null;

        if (startDate.equals(endDate) && startTime != null && endTime != null)
            return endTime.isAfter(startTime);

        return !endDate.isBefore(startDate);
    }

    private void applyClient(Service service, @Nullable ServiceClientRequest request){

        if (request == null)
            return;

        if ((request.id() == null) == (request.create() == null))
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "send either client.id or client.create");

        if (request.addressId() != null && request.createAddress() != null)
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "send either client.addressId or client.createAddress");

        Client client = request.id() != null
                ? clientRegistry.find(request.id())
                : clientRegistry.create(request.create());

        ClientAddress address = null;

        if (request.addressId() != null)
            address = clientRegistry.findAddress(client, request.addressId());
        else if (request.createAddress() != null)
            address = clientRegistry.addAddress(client, request.createAddress());

        service.setClient(client, address);
    }

    public record ServiceClientRequest(
            @Nullable Long id,
            @Nullable @Valid ClientRequest create,
            @Nullable Long addressId,
            @Nullable @Valid AddressDTO createAddress
    ) {}

    public record OpenServiceRequest(
            @NotNull Long os,
            @Nullable LocalDate expectedStartDate,
            @Nullable LocalTime expectedStartTime,
            @Nullable LocalDate expectedEndDate,
            @Nullable LocalTime expectedEndTime,
            @Nullable @Valid ServiceClientRequest client
    ) {}

    public record AssignUsersRequest(@NotNull List<Long> userIds) {}

    public record UpdateServiceRequest(
            @Nullable Long os,
            @Nullable Boolean replaceExpectedPeriod,
            @Nullable LocalDate expectedStartDate,
            @Nullable LocalTime expectedStartTime,
            @Nullable LocalDate expectedEndDate,
            @Nullable LocalTime expectedEndTime,
            @Nullable @Valid ServiceClientRequest client
    ) {}

}
