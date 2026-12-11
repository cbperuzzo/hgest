package com.lumem.hgest.controllers;

import com.lumem.hgest.model.role.RoleEnum;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("api/service/self")
@Transactional
public class SelfServiceController {

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;

    public SelfServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @GetMapping("/available")
    public Page<ServiceDTO> getAvailable(
            @AuthenticationPrincipal SecurityUser caller,
            @RequestParam(required = false) String q,
            @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.DESC) Pageable pageable
    ){

        long userId = caller.getId();
        Page<Service> services;

        if (q == null || q.isBlank()) {
            services = serviceRepository.findByClosedFalseAndAssigneesId(userId, pageable);
        }
        else if (q.trim().matches("\\d{1,18}")) {
            services = serviceRepository.findByClosedFalseAndAssigneesIdAndOs(userId, Long.parseLong(q.trim()), pageable);
        }
        else {
            services = serviceRepository.findByClosedFalseAndAssigneesIdAndTitleContainingIgnoreCase(userId, q.trim(), pageable);
        }

        return services.map(ServiceDTO::new);
    }

    @GetMapping("/finished")
    public Page<ServiceDTO> getFinished(
            @AuthenticationPrincipal SecurityUser caller,
            @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.DESC) Pageable pageable
    ){

        return serviceRepository
                .findByClosedTrueAndAssigneesId(caller.getId(), pageable)
                .map(ServiceDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public ServiceDTO getOne(@PathVariable("id") long id, @AuthenticationPrincipal SecurityUser caller){

        boolean manager = caller.getRole().hasControlOver(RoleEnum.WORKER);

        if (!manager && !storedUserRepository.existsByIdAndAssignedServicesId(caller.getId(), id))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        return serviceRepository.findById(id)
                .map(ServiceDTO::new)
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));
    }
}
