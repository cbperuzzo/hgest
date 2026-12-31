package com.lumem.hgest.model.task;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "task_serial_unique", columnNames = {"service_id", "serial_number"}))
public class Task {
    @Id
    @GeneratedValue
    private long id;

    private int serialNumber;

    private boolean done;

    private String description;

    private LocalDateTime expectedStart;
    private LocalDateTime expectedEnd;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "task_assignment",
            joinColumns = @JoinColumn(name = "task_id"),
            inverseJoinColumns = @JoinColumn(name = "user_id"))
    private Set<StoredUser> assignees = new LinkedHashSet<>();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_id",nullable = false)
    private Service service;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shift_id",nullable = true)
    private Shift completionShift;

    public Task() {
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public boolean isDone() {
        return done;
    }

    public void setDone(boolean done) {
        this.done = done;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public LocalDateTime getExpectedStart() {
        return expectedStart;
    }

    public void setExpectedStart(LocalDateTime expectedStart) {
        this.expectedStart = expectedStart;
    }

    public LocalDateTime getExpectedEnd() {
        return expectedEnd;
    }

    public void setExpectedEnd(LocalDateTime expectedEnd) {
        this.expectedEnd = expectedEnd;
    }

    public Set<StoredUser> getAssignees() {
        return assignees;
    }

    public void setAssignees(Set<StoredUser> assignees) {
        this.assignees = assignees;
    }

    public boolean isAssignedTo(long userId) {
        return assignees.stream().anyMatch(user -> user.getId() == userId);
    }

    public Service getService() {
        return service;
    }

    public void placeIn(Service service) {
        this.service = service;
        this.serialNumber = service.takeNextTaskSerial();
    }

    public int getSerialNumber() {
        return serialNumber;
    }

    public Shift getCompletionShift() {
        return completionShift;
    }

    public void setCompletionShift(Shift completionShift) {
        this.completionShift = completionShift;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Task other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return Task.class.hashCode();
    }
}
