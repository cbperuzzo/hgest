package com.lumem.hgest.model.client;

import com.lumem.hgest.model.service.Address;
import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.repository.ClientRepository;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import org.springframework.stereotype.Component;

@Component
public class ClientRegistry {

    private final ClientRepository clientRepository;

    public ClientRegistry(ClientRepository clientRepository) {
        this.clientRepository = clientRepository;
    }

    public Client find(long id) {
        return clientRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.CLIENT_NOT_FOUND));
    }

    public ClientAddress findAddress(Client client, long addressId) {
        return client.getAddresses().stream()
                .filter(address -> address.getId() == addressId)
                .findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.ADDRESS_NOT_FOUND));
    }

    public Client create(ClientRequest request) {
        return save(new Client(), request);
    }

    public Client save(Client client, ClientRequest request) {
        String document = ClientDocument.normalize(request.document());

        if (document != null) {
            if (!ClientDocument.isValid(document))
                throw new ApiException(ErrorCode.INVALID_DOCUMENT);

            if (clientRepository.existsByDocumentAndIdNot(document, client.getId()))
                throw new ApiException(ErrorCode.DOCUMENT_TAKEN);
        }

        client.setName(request.name().trim());
        client.setPhone(blankToNull(request.phone()));
        client.setEmail(blankToNull(request.email()));
        client.setDocument(document);

        return clientRepository.save(client);
    }

    public ClientAddress addAddress(Client client, AddressDTO request) {
        ClientAddress address = new ClientAddress(client, filled(request));
        client.getAddresses().add(address);
        clientRepository.flush();

        return client.getAddresses().getLast();
    }

    public Address filled(AddressDTO request) {
        Address address = request.toAddress();

        if (address == null)
            throw new ApiException(ErrorCode.ADDRESS_EMPTY);

        return address;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
