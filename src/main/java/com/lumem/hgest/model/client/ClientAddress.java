package com.lumem.hgest.model.client;

import com.lumem.hgest.model.service.Address;
import jakarta.persistence.*;

@Entity
public class ClientAddress {

    @Id
    @GeneratedValue
    private long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Embedded
    private Address address;

    public ClientAddress() {
    }

    public ClientAddress(Client client, Address address) {
        this.client = client;
        this.address = address;
    }

    public long getId() {
        return id;
    }

    public Client getClient() {
        return client;
    }

    public Address getAddress() {
        return address;
    }

    public void setAddress(Address address) {
        this.address = address;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ClientAddress other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return ClientAddress.class.hashCode();
    }
}
