package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
public class ServiceController {

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;

    public ServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @PostMapping("/open")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> openService(@Valid @RequestBody OpenServiceRequest request){
        Service service = new Service(request.title());
        service.setOpenDate(LocalDate.now());
        service.setOpenTime(LocalTime.now());
        service.setDescription(request.description());
        service.setClosed(false);
        service.setOs(request.os);

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/close/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> closeService(@PathVariable("id") Long id){

        if (!serviceRepository.existsById(id)){
            return ResponseEntity.status(400).body("no such service");
        }

        Service service = serviceRepository.getReferenceById(id);

        if (service.isClosed()){
            return ResponseEntity.status(400).body("already closed");
        }

        service.setClosed(true);
        service.setCloseTime(LocalTime.now());
        service.setCloseDate(LocalDate.now());

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/update/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> update(
            @PathVariable Long id,
            @Valid @RequestBody UpdateServiceRequest request
    ){

        if (!serviceRepository.existsById(id))
            return ResponseEntity.badRequest().body("service not found");

        Service service = serviceRepository.getReferenceById(id);

        if (request.title() != null && !request.title().isEmpty())
            service.setTitle(request.title());

        if (request.description() != null && !request.description.isEmpty())
            service.setDescription(request.description());

        if (request.os() != null)
            service.setOs(request.os());

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }

    @GetMapping("/search")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public Page<ServiceDTO> getByTitle(
            @RequestParam String title,
            @PageableDefault(size = 5) Pageable pageable
    ){

        return serviceRepository
                .findByTitleContainingIgnoreCase(title, pageable)
                .map(ServiceDTO::new);
    }

    // open services any logged-in user can pick when starting a shift
    @GetMapping("/available")
    public Page<ServiceDTO> getAvailable(
            @RequestParam(required = false) String q,
            @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.DESC) Pageable pageable
    ){
        Page<Service> services;

        if (q == null || q.isBlank()) {
            services = serviceRepository.findByClosedFalse(pageable);
        }
        else if (q.trim().matches("\\d{1,18}")) {
            services = serviceRepository.findByClosedFalseAndOs(Long.parseLong(q.trim()), pageable);
        }
        else {
            services = serviceRepository.findByClosedFalseAndTitleContainingIgnoreCase(q.trim(), pageable);
        }

        return services.map(ServiceDTO::new);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> getById(@PathVariable Long id){

        if (!serviceRepository.existsById(id))
            return ResponseEntity.status(400).body("no such service");

        return ResponseEntity.ok(new ServiceDTO(serviceRepository.getReferenceById(id)));

    }

    @GetMapping("/by-os")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public Page<ServiceDTO> getByOs(
            @RequestParam long os,
            @PageableDefault(size = 5) Pageable pageable
    ){

        return serviceRepository
                .findByOs(os, pageable)
                .map(ServiceDTO::new);
    }

    @GetMapping("")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public Page<ServiceDTO> getAll(
            @RequestParam(required = false) Boolean closed,
            @RequestParam(required = false) LocalDate startDate,
            @RequestParam(required = false) LocalDate endDate,
            @PageableDefault(size = 5) Pageable pageable
    ){
        if (startDate == null){
            startDate = LocalDate.now().minusMonths(1);
        }
        if (endDate == null){
            endDate = LocalDate.now();
        }

        return serviceRepository
                .findWithFilters(closed, startDate, endDate, pageable)
                .map(ServiceDTO::new);
    }


    @PostMapping("/assign/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> assign(@PathVariable("id") Long id, @Valid @RequestBody AssignUsersRequest request){

        if (!serviceRepository.existsById(id))
            return ResponseEntity.status(400).body("no such service");

        Service service = serviceRepository.getReferenceById(id);

        if (service.isClosed())
            return ResponseEntity.status(400).body("already closed");

        if (request.userIds() == null || request.userIds().isEmpty())
            return ResponseEntity.status(400).body("no users provided");

        // findAllById rejects a null element outright, so catch it here as a 400
        if (request.userIds().contains(null))
            return ResponseEntity.status(400).body("user ids cannot be null");

        List<Long> wanted = request.userIds().stream().distinct().toList();

        // one batch fetch instead of an existsById per id, and the rows are needed
        // anyway to check that nobody in the batch is disabled
        List<StoredUser> found = storedUserRepository.findAllById(wanted);

        if (found.size() != wanted.size()){
            Set<Long> foundIds = found.stream().map(StoredUser::getId).collect(Collectors.toSet());

            return ResponseEntity.status(400).body("no such user: " + wanted.stream()
                    .filter(wantedId -> !foundIds.contains(wantedId))
                    .map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }

        String inactive = found.stream()
                .filter(user -> !user.isActive())
                .map(StoredUser::getUserName)
                .collect(Collectors.joining(", "));

        if (!inactive.isEmpty())
            return ResponseEntity.status(400).body("inactive user: " + inactive);

        // Service owns the join table, so the write has to go through this side;
        // the Set drops anyone already assigned
        service.getAssignees().addAll(found);

        serviceRepository.save(service);

        return ResponseEntity.ok().build();
    }


    public record OpenServiceRequest(@NotNull String title, String description,@NotNull Long os) {}

    public record AssignUsersRequest(@NotNull List<Long> userIds) {}

    public record UpdateServiceRequest(@Nullable String title,@Nullable String description,@Nullable Long os) {}

}
