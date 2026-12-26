package com.lumem.hgest.model.client;

import java.util.List;

public record ClientDTO(
        long id,
        String name,
        String phone,
        String email,
        String document,
        List<ClientAddressDTO> addresses
) {

    public ClientDTO(Client client) {
        this(
                client.getId(),
                client.getName(),
                client.getPhone(),
                client.getEmail(),
                client.getDocument(),
                client.getAddresses().stream().map(ClientAddressDTO::new).toList()
        );
    }
}
