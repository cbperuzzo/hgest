package com.lumem.hgest.controllers;

import com.lumem.hgest.model.bundle.ServiceBundle;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.model.service.ServiceFilter;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftPhoto;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceBundleRepository;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.repository.spec.ServiceSpecifications;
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
import org.springframework.data.domain.Sort;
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
    private final TaskRepository taskRepository;
    private final ServiceCompletionRequestRepository completionRequestRepository;
    private final PhotoStorage photoStorage;
    private final ServiceBundleRepository bundleRepository;

    public ServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, ShiftRepository shiftRepository, TaskRepository taskRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage, ServiceBundleRepository bundleRepository) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.shiftRepository = shiftRepository;
        this.taskRepository = taskRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
        this.bundleRepository = bundleRepository;
    }

    @PostMapping("/open")
    public ServiceDTO openService(@Valid @RequestBody OpenServiceRequest request){

        String description = description(request.description());
        ServiceBundle bundle = openBundle(request.bundleId());

        Integer serialNumber = request.serialNumber() != null ? request.serialNumber() : bundle.getNextServiceSerial();

        if (serialNumber == null)
            throw new ApiException(ErrorCode.SERIAL_LIMIT_REACHED);

        checkSerialNumber(bundle, serialNumber, 0);

        Service service = new Service();
        service.placeIn(bundle, serialNumber);
        service.setDescription(description);
        service.setOpenDate(LocalDate.now());
        service.setOpenTime(LocalTime.now());
        service.setClosed(false);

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

        openBundle(service.getBundle().getId());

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

        service.setDescription(description(request.description()));

        if (request.serialNumber() != null && request.serialNumber() != service.getSerialNumber())
            changeSerialNumber(service, request.serialNumber());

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
    public Page<ServiceDTO> list(ServiceFilter filter, @PageableDefault(size = 5, sort = "id", direction = Sort.Direction.DESC) Pageable pageable){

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

        for (Task task : taskRepository.findByServiceIdAndDoneFalse(service.getId()))
            found.forEach(task.getAssignees()::remove);

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    private void checkSerialNumber(ServiceBundle bundle, int serialNumber, long serviceId){

        if (serialNumber < 1 || serialNumber > ServiceBundle.MAX_SERVICES)
            throw new ApiException(ErrorCode.INVALID_SERVICE_SERIAL);

        if (serviceRepository.existsByBundleIdAndSerialNumberAndIdNot(bundle.getId(), serialNumber, serviceId))
            throw new ApiException(ErrorCode.SERVICE_SERIAL_TAKEN);
    }

    private void changeSerialNumber(Service service, int serialNumber){

        ServiceBundle bundle = lockBundle(service.getBundle().getId());
        checkSerialNumber(bundle, serialNumber, service.getId());

        boolean wasLast = service.getSerialNumber() == bundle.getLastServiceSerial();
        service.setSerialNumber(serialNumber);

        if (wasLast) {
            serviceRepository.flush();
            bundle.setLastServiceSerial(serviceRepository.findLastSerial(bundle.getId()));
        }
    }

    private ServiceBundle lockBundle(long id){
        return bundleRepository.findForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.BUNDLE_NOT_FOUND));
    }

    private ServiceBundle openBundle(long id){

        ServiceBundle bundle = lockBundle(id);

        if (bundle.isClosed())
            throw new ApiException(ErrorCode.BUNDLE_CLOSED);

        return bundle;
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

    private static String description(@Nullable String text){

        if (text == null || text.isBlank())
            throw new ApiException(ErrorCode.SERVICE_DESCRIPTION_EMPTY);

        return text.trim();
    }

    public record OpenServiceRequest(@NotNull Long bundleId, @Nullable Integer serialNumber, @Size(max = 255) String description) {}

    public record AssignUsersRequest(@NotNull List<Long> userIds) {}

    public record UpdateServiceRequest(@Nullable Integer serialNumber, @Size(max = 255) String description) {}

}
