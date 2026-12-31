package com.lumem.hgest.controllers;

import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientAddress;
import com.lumem.hgest.model.client.ClientAddressDTO;
import com.lumem.hgest.model.client.ClientDTO;
import com.lumem.hgest.model.client.ClientFilter;
import com.lumem.hgest.model.client.ClientRegistry;
import com.lumem.hgest.model.client.ClientRequest;
import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.repository.ClientRepository;
import com.lumem.hgest.repository.ServiceBundleRepository;
import com.lumem.hgest.repository.spec.ClientSpecifications;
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

@RestController
@RequestMapping("api/client")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ClientController {

    private final ClientRepository clientRepository;
    private final ServiceBundleRepository bundleRepository;
    private final ClientRegistry clientRegistry;

    public ClientController(ClientRepository clientRepository, ServiceBundleRepository bundleRepository, ClientRegistry clientRegistry) {
        this.clientRepository = clientRepository;
        this.bundleRepository = bundleRepository;
        this.clientRegistry = clientRegistry;
    }

    @GetMapping("")
    public Page<ClientDTO> list(ClientFilter filter, @PageableDefault(size = 20, sort = "name") Pageable pageable){

        return clientRepository
                .findAll(ClientSpecifications.matching(filter), pageable)
                .map(ClientDTO::new);
    }

    @GetMapping("/{id:\\d+}")
    public ClientDTO getById(@PathVariable("id") long id){

        return new ClientDTO(clientRegistry.find(id));
    }

    @PostMapping("/create")
    public ClientDTO create(@Valid @RequestBody CreateClientRequest request){

        Client client = clientRegistry.create(request.client());

        if (request.address() != null)
            clientRegistry.addAddress(client, request.address());

        return new ClientDTO(client);
    }

    @PostMapping("/update/{id}")
    public ClientDTO update(@PathVariable("id") long id, @Valid @RequestBody ClientRequest request){

        return new ClientDTO(clientRegistry.save(clientRegistry.find(id), request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") long id){

        Client client = clientRegistry.find(id);

        if (bundleRepository.existsByClientId(id))
            throw new ApiException(ErrorCode.CLIENT_IN_USE);

        clientRepository.delete(client);

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/address/create")
    public ClientAddressDTO addAddress(@PathVariable("id") long id, @Valid @RequestBody AddressDTO request){

        return new ClientAddressDTO(clientRegistry.addAddress(clientRegistry.find(id), request));
    }

    @PostMapping("/{id}/address/update/{addressId}")
    public ClientAddressDTO updateAddress(
            @PathVariable("id") long id,
            @PathVariable("addressId") long addressId,
            @Valid @RequestBody AddressDTO request
    ){

        ClientAddress address = clientRegistry.findAddress(clientRegistry.find(id), addressId);
        address.setAddress(clientRegistry.filled(request));

        return new ClientAddressDTO(address);
    }

    @DeleteMapping("/{id}/address/{addressId}")
    public ResponseEntity<?> deleteAddress(@PathVariable("id") long id, @PathVariable("addressId") long addressId){

        Client client = clientRegistry.find(id);
        ClientAddress address = clientRegistry.findAddress(client, addressId);

        if (bundleRepository.existsByClientAddressId(addressId))
            throw new ApiException(ErrorCode.ADDRESS_IN_USE);

        client.getAddresses().remove(address);

        return ResponseEntity.noContent().build();
    }

    public record CreateClientRequest(@NotNull @Valid ClientRequest client, @Nullable @Valid AddressDTO address) { }
}
