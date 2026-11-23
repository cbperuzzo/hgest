package com.lumem.hgest.model.user;

import com.lumem.hgest.model.role.RoleEnum;
import com.lumem.hgest.model.service.Service;
import jakarta.persistence.*;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;


@Entity(name = "user_info")
public class StoredUser {
    @Id
    @GeneratedValue
    private long id;

    private boolean active;

    @Column(unique = true)
    private String userName;

    @Column(unique = true)
    private String email;

    @Enumerated(EnumType.STRING)
    private RoleEnum role;

    private String hash;

    @ManyToMany(mappedBy = "assignees")
    private Set<Service> assignedServices = new LinkedHashSet<>();


    public StoredUser(long id, String hash, RoleEnum role, String userName, boolean active) {
        this.id = id;
        this.hash = hash;
        this.role = role;
        this.userName = userName;
        this.active = active;
    }

    public StoredUser(String hash, RoleEnum role, String userName) {
        this.hash = hash;
        this.role = role;
        this.userName = userName;
    }

    public StoredUser() {
    }

    public RoleEnum getRole(){
        return role;
    }

    public void setRole(RoleEnum role) {
        this.role = role;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = normalizeEmail(email);
    }

    public static String normalizeEmail(String email) {
        return email == null || email.isBlank() ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public void setHash(String password) {
        this.hash = password;
    }

    public String getHash(){
        return hash;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Set<Service> getAssignedServices() {
        return assignedServices;
    }

    public void setAssignedServices(Set<Service> assignedServices) {
        this.assignedServices = assignedServices;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StoredUser other)) return false;
        return getUserName() != null && getUserName().equals(other.getUserName());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getUserName());
    }

}

