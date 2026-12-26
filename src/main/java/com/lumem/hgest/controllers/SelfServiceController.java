package com.lumem.hgest.controllers;

import com.lumem.hgest.model.role.RoleEnum;
import com.lumem.hgest.model.service.ServiceDTO;
import com.lumem.hgest.model.service.ServiceFilter;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.spec.ServiceSpecifications;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;

@RestController
@RequestMapping("api/service/self")
@Transactional
public class SelfServiceController {

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;
    private final ZoneId zone;

    public SelfServiceController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, @Value("${hgest.timezone:America/Sao_Paulo}") String timezone) {
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.zone = ZoneId.of(timezone);
    }

    @GetMapping("")
    public Page<ServiceDTO> list(
            ServiceFilter filter,
            @PageableDefault(size = 20) Pageable pageable,
            @AuthenticationPrincipal SecurityUser caller
    ){

        return serviceRepository
                .findAll(ServiceSpecifications.assignedTo(caller.getId())
                        .and(ServiceSpecifications.matching(filter))
                        .and(ServiceSpecifications.orderedByNearestStart(LocalDate.now(zone).minusDays(1))), pageable)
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
