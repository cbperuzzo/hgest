package com.lumem.hgest.controllers;

import com.lumem.hgest.model.bundle.ServiceBundle;
import com.lumem.hgest.model.bundle.ServiceBundleDTO;
import com.lumem.hgest.model.bundle.ServiceBundleFilter;
import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientAddress;
import com.lumem.hgest.model.client.ClientRegistry;
import com.lumem.hgest.model.client.ClientRequest;
import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.repository.ServiceBundleRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.spec.ServiceBundleSpecifications;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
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
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/service-bundle")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ServiceBundleController {

    private final ServiceBundleRepository bundleRepository;
    private final ServiceRepository serviceRepository;
    private final ClientRegistry clientRegistry;

    public ServiceBundleController(ServiceBundleRepository bundleRepository, ServiceRepository serviceRepository, ClientRegistry clientRegistry) {
        this.bundleRepository = bundleRepository;
        this.serviceRepository = serviceRepository;
        this.clientRegistry = clientRegistry;
    }

    @GetMapping("")
    public Page<ServiceBundleDTO> list(ServiceBundleFilter filter, @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.DESC) Pageable pageable){

        return bundleRepository
                .findAll(ServiceBundleSpecifications.matching(filter), pageable)
                .map(ServiceBundleDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public ServiceBundleDTO getById(@PathVariable("id") long id){

        return bundleRepository.findById(id)
                .map(ServiceBundleDTO::new)
                .orElseThrow(() -> new ApiException(ErrorCode.BUNDLE_NOT_FOUND));
    }

    @PostMapping("/create")
    public ServiceBundleDTO create(@Valid @RequestBody BundleRequest request){

        if (request.client() == null)
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "client is required");

        ServiceBundle bundle = new ServiceBundle();
        bundle.open(LocalDate.now(), LocalTime.now());
        applySerialNumber(bundle, request.serialNumber());
        applyClient(bundle, request.client());

        return new ServiceBundleDTO(bundleRepository.save(bundle));
    }

    @PostMapping("/update/{id}")
    public ServiceBundleDTO update(@PathVariable("id") long id, @Valid @RequestBody BundleRequest request){

        ServiceBundle bundle = findForUpdate(id);

        if (request.serialNumber() != null)
            applySerialNumber(bundle, request.serialNumber());

        if (request.client() != null)
            applyClient(bundle, request.client());

        return new ServiceBundleDTO(bundleRepository.save(bundle));
    }

    @PostMapping("/close/{id}")
    public ServiceBundleDTO close(@PathVariable("id") long id){

        ServiceBundle bundle = findForUpdate(id);

        if (bundle.isClosed())
            throw new ApiException(ErrorCode.BUNDLE_CLOSED);

        List<Service> open = serviceRepository.findByBundleIdAndClosedFalseOrderBySerialNumber(id);

        if (!open.isEmpty())
            throw new ApiException(ErrorCode.BUNDLE_HAS_OPEN_SERVICES, "open services: " + open.stream()
                    .map(service -> "%03d".formatted(service.getSerialNumber()))
                    .collect(Collectors.joining(", ")));

        bundle.close(LocalDate.now(), LocalTime.now());

        return new ServiceBundleDTO(bundleRepository.save(bundle));
    }

    @PostMapping("/reopen/{id}")
    public ServiceBundleDTO reopen(@PathVariable("id") long id){

        ServiceBundle bundle = findForUpdate(id);

        if (!bundle.isClosed())
            throw new ApiException(ErrorCode.BUNDLE_NOT_CLOSED);

        bundle.reopen();

        return new ServiceBundleDTO(bundleRepository.save(bundle));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") long id){

        ServiceBundle bundle = findForUpdate(id);

        if (serviceRepository.existsByBundleId(id))
            throw new ApiException(ErrorCode.BUNDLE_IN_USE);

        bundleRepository.delete(bundle);

        return ResponseEntity.noContent().build();
    }

    private ServiceBundle findForUpdate(long id){
        return bundleRepository.findForUpdate(id)
                .orElseThrow(() -> new ApiException(ErrorCode.BUNDLE_NOT_FOUND));
    }

    private void applySerialNumber(ServiceBundle bundle, @Nullable Integer serialNumber){

        if (serialNumber == null || serialNumber < 1 || serialNumber > ServiceBundle.MAX_SERIAL_NUMBER)
            throw new ApiException(ErrorCode.INVALID_BUNDLE_SERIAL);

        if (bundleRepository.existsBySerialNumberAndIdNot(serialNumber, bundle.getId()))
            throw new ApiException(ErrorCode.BUNDLE_SERIAL_TAKEN);

        bundle.setSerialNumber(serialNumber);
    }

    private void applyClient(ServiceBundle bundle, BundleClientRequest request){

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

        bundle.setClient(client, address);
    }

    public record BundleClientRequest(
            @Nullable Long id,
            @Nullable @Valid ClientRequest create,
            @Nullable Long addressId,
            @Nullable @Valid AddressDTO createAddress
    ) {}

    public record BundleRequest(
            @Nullable Integer serialNumber,
            @Nullable @Valid BundleClientRequest client
    ) {}

}
