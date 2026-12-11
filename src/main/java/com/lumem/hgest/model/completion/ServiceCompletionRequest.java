package com.lumem.hgest.model.completion;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.persistence.*;

import java.time.Instant;

// raised by a worker when they close a shift and believe the service is finished;
// the service itself is only closed once a supervisor accepts
@Entity
public class ServiceCompletionRequest {

    @Id
    @GeneratedValue
    private long id;

    @Enumerated(EnumType.STRING)
    private CompletionStatus status;

    // the service is reachable through the shift, so it is not stored again here.
    // unique: a shift closes exactly once, so it can raise at most one request
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shift_id", nullable = false, unique = true)
    private Shift shift;

    private Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by_id")
    private StoredUser reviewedBy;

    private Instant reviewedAt;

    @Column(length = 255)
    private String reviewNote;

    public ServiceCompletionRequest() {
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public void setRequestedAt(Instant requestedAt) {
        this.requestedAt = requestedAt;
    }

    public StoredUser getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(StoredUser reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(Instant reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public String getReviewNote() {
        return reviewNote;
    }

    public void setReviewNote(String reviewNote) {
        this.reviewNote = reviewNote;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public CompletionStatus getStatus() {
        return status;
    }

    public void setStatus(CompletionStatus status) {
        this.status = status;
    }

    public Shift getShift() {
        return shift;
    }

    public void setShift(Shift shift) {
        this.shift = shift;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ServiceCompletionRequest other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return ServiceCompletionRequest.class.hashCode();
    }
}
