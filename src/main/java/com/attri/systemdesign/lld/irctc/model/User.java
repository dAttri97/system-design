package com.attri.systemdesign.lld.irctc.model;

import com.attri.systemdesign.lld.irctc.exception.InvalidRequestException;

public record User(String id, String name, String email, UserRole role) {

    public User {
        if (name == null || name.isBlank()) {
            throw new InvalidRequestException("User name is required");
        }
        if (email == null || !email.contains("@")) {
            throw new InvalidRequestException("A valid email is required, got " + email);
        }
        if (role == null) {
            throw new InvalidRequestException("User role is required");
        }
    }

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }

    @Override
    public String toString() {
        return name + " (" + role + ")";
    }
}
