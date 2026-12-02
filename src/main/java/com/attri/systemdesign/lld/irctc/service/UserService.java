package com.attri.systemdesign.lld.irctc.service;

import com.attri.systemdesign.lld.irctc.exception.PermissionDeniedException;
import com.attri.systemdesign.lld.irctc.exception.ResourceNotFoundException;
import com.attri.systemdesign.lld.irctc.model.User;
import com.attri.systemdesign.lld.irctc.model.UserRole;
import com.attri.systemdesign.lld.irctc.repository.UserRepository;

import java.util.UUID;

/** Registration and the two authorisation questions the rest of the system asks. */
public final class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public User register(String name, String email, UserRole role) {
        return userRepository.save(new User(UUID.randomUUID().toString(), name, email, role));
    }

    public User requireUser(String userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
    }

    /** Gate for every {@code /admin/*} operation (FR1-FR3). */
    public User requireAdmin(String userId) {
        User user = requireUser(userId);
        if (!user.isAdmin()) {
            throw new PermissionDeniedException(user.name() + " is not an operator and cannot manage timetables");
        }
        return user;
    }
}
