package com.lumem.hgest.model.service;

import com.lumem.hgest.model.bundle.ServiceBundle;

import java.time.LocalDate;
import java.time.LocalTime;

public record ServiceDTO(
        long id,
        int serialNumber,
        String description,
        LocalDate openDate,
        LocalTime openTime,
        LocalDate closeDate,
        LocalTime closeTime,
        boolean closed,
        Integer nextTaskSerial,
        long bundleId,
        int bundleSerial,
        boolean bundleClosed,
        long clientId,
        String clientName,
        AddressDTO address
) {

    public ServiceDTO(Service service) {
        this(service, service.getBundle());
    }

    private ServiceDTO(Service service, ServiceBundle bundle) {
        this(
                service.getId(),
                service.getSerialNumber(),
                service.getDescription(),
                service.getOpenDate(),
                service.getOpenTime(),
                service.getCloseDate(),
                service.getCloseTime(),
                service.isClosed(),
                service.getNextTaskSerial(),
                bundle.getId(),
                bundle.getSerialNumber(),
                bundle.isClosed(),
                bundle.getClient().getId(),
                bundle.getClient().getName(),
                AddressDTO.of(bundle.getAddress())
        );
    }
}
