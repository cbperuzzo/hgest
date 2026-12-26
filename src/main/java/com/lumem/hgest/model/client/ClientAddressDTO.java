package com.lumem.hgest.model.client;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.lumem.hgest.model.service.AddressDTO;

public record ClientAddressDTO(long id, @JsonUnwrapped AddressDTO address) {

    public ClientAddressDTO(ClientAddress address) {
        this(address.getId(), AddressDTO.of(address.getAddress()));
    }
}
