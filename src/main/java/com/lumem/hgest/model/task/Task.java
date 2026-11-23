package com.lumem.hgest.model.task;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.shift.Shift;
import jakarta.persistence.*;

@Entity
public class Task {
    @Id
    @GeneratedValue
    private long id;

    private boolean done;

    private String description;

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

    public Service getService() {
        return service;
    }

    public void setService(Service service) {
        this.service = service;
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
