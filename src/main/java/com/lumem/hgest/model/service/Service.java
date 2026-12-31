package com.lumem.hgest.model.service;

import com.lumem.hgest.model.bundle.ServiceBundle;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.persistence.*;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity(name = "service")
@Table(uniqueConstraints = @UniqueConstraint(name = "service_serial_unique", columnNames = {"bundle_id", "serial_number"}))
@DynamicUpdate
public class Service {

    public static final int MAX_TASKS = 999;

    @Id
    @GeneratedValue
    private long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bundle_id", nullable = false)
    private ServiceBundle bundle;

    private int serialNumber;

    @Column(nullable = false)
    private String description;

    private int lastTaskSerial;

    private LocalDate openDate;
    private LocalTime openTime;

    private LocalDate closeDate;
    private LocalTime closeTime;

    private boolean closed;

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

    public ServiceBundle getBundle() {
        return bundle;
    }

    public void placeIn(ServiceBundle bundle, int serialNumber) {
        this.bundle = bundle;
        setSerialNumber(serialNumber);
    }

    public void setSerialNumber(int serialNumber) {
        this.serialNumber = serialNumber;
        bundle.setLastServiceSerial(Math.max(bundle.getLastServiceSerial(), serialNumber));
    }

    public int getSerialNumber() {
        return serialNumber;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getNextTaskSerial() {
        return lastTaskSerial < MAX_TASKS ? lastTaskSerial + 1 : null;
    }

    public int takeNextTaskSerial() {
        return ++lastTaskSerial;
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
