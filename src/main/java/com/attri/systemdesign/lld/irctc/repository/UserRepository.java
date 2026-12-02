package com.attri.systemdesign.lld.irctc.repository;

import com.attri.systemdesign.lld.irctc.model.User;

import java.util.Optional;

public interface UserRepository {

    User save(User user);

    Optional<User> findById(String id);
}
