package com.lumem.hgest.model.bundle;

import com.lumem.hgest.model.service.AddressDTO;

import java.time.LocalDate;
import java.time.LocalTime;

public record ServiceBundleDTO(
        long id,
        int serialNumber,
        long clientId,
        String clientName,
        Long addressId,
        AddressDTO address,
        LocalDate openDate,
        LocalTime openTime,
        LocalDate closeDate,
        LocalTime closeTime,
        boolean closed,
        Integer nextServiceSerial
) {

    public ServiceBundleDTO(ServiceBundle bundle) {
        this(
                bundle.getId(),
                bundle.getSerialNumber(),
                bundle.getClient().getId(),
                bundle.getClient().getName(),
                bundle.getClientAddress() == null ? null : bundle.getClientAddress().getId(),
                AddressDTO.of(bundle.getAddress()),
                bundle.getOpenDate(),
                bundle.getOpenTime(),
                bundle.getCloseDate(),
                bundle.getCloseTime(),
                bundle.isClosed(),
                bundle.getNextServiceSerial()
        );
    }
}
