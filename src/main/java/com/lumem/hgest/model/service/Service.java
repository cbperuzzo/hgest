package com.lumem.hgest.model.service;

import com.lumem.hgest.model.client.Client;
import com.lumem.hgest.model.client.ClientAddress;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity(name = "service")
public class Service {
    @Id
    @GeneratedValue
    private long id;
    private long os;

    private LocalDate openDate;
    private LocalTime openTime;

    private LocalDate closeDate;
    private LocalTime closeTime;

    private boolean closed;

    private LocalDate expectedStartDate;
    private LocalTime expectedStartTime;

    private LocalDate expectedEndDate;
    private LocalTime expectedEndTime;

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "street", column = @Column(name = "address_street")),
            @AttributeOverride(name = "number", column = @Column(name = "address_number")),
            @AttributeOverride(name = "complement", column = @Column(name = "address_complement")),
            @AttributeOverride(name = "neighborhood", column = @Column(name = "address_neighborhood")),
            @AttributeOverride(name = "city", column = @Column(name = "address_city"))
    })
    private Address address;

    private String clientName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    private Client client;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_address_id")
    private ClientAddress clientAddress;

    @OneToMany(fetch = FetchType.LAZY,mappedBy = "service")
    private Set<Shift> shifts = new LinkedHashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "service_assignment",
            joinColumns = @JoinColumn(name = "service_id"),
            inverseJoinColumns = @JoinColumn(name = "userEmployee_id"))
    private Set<StoredUser> assignees = new LinkedHashSet<>();

    @OneToMany(mappedBy = "service",fetch = FetchType.LAZY,
            cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<Task> tasks = new LinkedHashSet<>();

    public LocalDate getOpenDate() {
        return openDate;
    }

    public void setOpenDate(LocalDate openDate) {
        this.openDate = openDate;
    }

    public LocalTime getOpenTime() {
        return openTime;
    }

    public void setOpenTime(LocalTime openTime) {
        this.openTime = openTime;
    }

    public LocalDate getCloseDate() {
        return closeDate;
    }

    public void setCloseDate(LocalDate closeDate) {
        this.closeDate = closeDate;
    }

    public LocalTime getCloseTime() {
        return closeTime;
    }

    public void setCloseTime(LocalTime closeTime) {
        this.closeTime = closeTime;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public long getOs() {
        return os;
    }

    public void setOs(long os) {
        this.os = os;
    }

    public Set<Shift> getShifts() {
        return shifts;
    }

    public void setShifts(Set<Shift> shifts) {
        this.shifts = shifts;
    }

    public boolean isClosed() {
        return closed;
    }

    public void setClosed(boolean closed) {
        this.closed = closed;
    }

    public LocalDate getExpectedStartDate() {
        return expectedStartDate;
    }

    public void setExpectedStartDate(LocalDate expectedStartDate) {
        this.expectedStartDate = expectedStartDate;
    }

    public LocalTime getExpectedStartTime() {
        return expectedStartTime;
    }

    public void setExpectedStartTime(LocalTime expectedStartTime) {
        this.expectedStartTime = expectedStartTime;
    }

    public LocalDate getExpectedEndDate() {
        return expectedEndDate;
    }

    public void setExpectedEndDate(LocalDate expectedEndDate) {
        this.expectedEndDate = expectedEndDate;
    }

    public LocalTime getExpectedEndTime() {
        return expectedEndTime;
    }

    public void setExpectedEndTime(LocalTime expectedEndTime) {
        this.expectedEndTime = expectedEndTime;
    }

    public Address getAddress() {
        if (client == null) return address;
        return clientAddress == null ? null : clientAddress.getAddress();
    }

    public String getClientName() {
        return client == null ? clientName : client.getName();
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

    public Set<StoredUser> getAssignees() {
        return assignees;
    }

    public void setAssignees(Set<StoredUser> assignees) {
        this.assignees = assignees;
    }

    public Set<Task> getTasks() {
        return tasks;
    }

    public void setTasks(Set<Task> tasks) {
        this.tasks = tasks;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Service other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return Service.class.hashCode();
    }
}
