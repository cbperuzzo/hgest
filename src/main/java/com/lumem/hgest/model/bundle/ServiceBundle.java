package com.lumem.hgest.model.bundle;

import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientAddress;
import com.lumem.hgest.model.service.Address;
import com.lumem.hgest.model.service.Service;
import jakarta.persistence.*;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@DynamicUpdate
public class ServiceBundle {

    public static final int MAX_SERIAL_NUMBER = 99_999;
    public static final int MAX_SERVICES = 999;

    @Id
    @GeneratedValue
    private long id;

    @Column(nullable = false, unique = true)
    private int serialNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_address_id")
    private ClientAddress clientAddress;

    private LocalDate openDate;
    private LocalTime openTime;

    private LocalDate closeDate;
    private LocalTime closeTime;

    private boolean closed;

    private int lastServiceSerial;

    @OneToMany(mappedBy = "bundle", fetch = FetchType.LAZY)
    @OrderBy("serialNumber")
    private Set<Service> services = new LinkedHashSet<>();

    public long getId() {
        return id;
    }

    public int getSerialNumber() {
        return serialNumber;
    }

    public void setSerialNumber(int serialNumber) {
        this.serialNumber = serialNumber;
    }

    public Client getClient() {
        return client;
    }

    public ClientAddress getClientAddress() {
        return clientAddress;
    }

    public void setClient(Client client, ClientAddress clientAddress) {
        this.client = client;
        this.clientAddress = clientAddress;
    }

    public Address getAddress() {
        return clientAddress == null ? null : clientAddress.getAddress();
    }

    public LocalDate getOpenDate() {
        return openDate;
    }

    public LocalTime getOpenTime() {
        return openTime;
    }

    public LocalDate getCloseDate() {
        return closeDate;
    }

    public LocalTime getCloseTime() {
        return closeTime;
    }

    public boolean isClosed() {
        return closed;
    }

    public void open(LocalDate date, LocalTime time) {
        this.openDate = date;
        this.openTime = time;
    }

    public void close(LocalDate date, LocalTime time) {
        this.closed = true;
        this.closeDate = date;
        this.closeTime = time;
    }

    public void reopen() {
        this.closed = false;
        this.closeDate = null;
        this.closeTime = null;
    }

    public Integer getNextServiceSerial() {
        return lastServiceSerial < MAX_SERVICES ? lastServiceSerial + 1 : null;
    }

    public int getLastServiceSerial() {
        return lastServiceSerial;
    }

    public void setLastServiceSerial(int lastServiceSerial) {
        this.lastServiceSerial = lastServiceSerial;
    }

    public Set<Service> getServices() {
        return services;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ServiceBundle other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return ServiceBundle.class.hashCode();
    }
}
