package com.garden.thermal.user;

import java.util.List;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.garden.thermal.common.ApiException;
import com.garden.thermal.user.dto.RegisterRequest;
import com.garden.thermal.user.dto.UpdateUserRequest;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<User> findAll() {
        return users.findAll();
    }

    @Transactional(readOnly = true)
    public User get(Long id) {
        return users.findById(id)
            .orElseThrow(() -> new ApiException(404, "User not found"));
    }

    @Transactional(readOnly = true)
    public User getByUsername(String username) {
        return users.findByUsername(username)
            .orElseThrow(() -> new ApiException(404, "User not found"));
    }

    @Transactional
    public User register(RegisterRequest req) {
        if (users.existsByUsername(req.username())) {
            throw new ApiException(409, "Username already taken");
        }
        if (users.existsByEmail(req.email())) {
            throw new ApiException(409, "Email already registered");
        }
        User user = new User();
        user.setUsername(req.username());
        user.setEmail(req.email());
        user.setFullName(req.fullName());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setApiKey(newApiKey());
        return users.save(user);
    }

    /** Issue a fresh device API key (invalidates the previous one). */
    @Transactional
    public User regenerateApiKey(Long id) {
        User user = get(id);
        user.setApiKey(newApiKey());
        return users.save(user);
    }

    static String newApiKey() {
        return "gt_" + UUID.randomUUID().toString().replace("-", "");
    }

    @Transactional
    public User update(Long id, UpdateUserRequest req) {
        User user = get(id);
        if (StringUtils.hasText(req.email()) && !req.email().equals(user.getEmail())) {
            if (users.existsByEmail(req.email())) {
                throw new ApiException(409, "Email already registered");
            }
            user.setEmail(req.email());
        }
        if (req.fullName() != null) {
            user.setFullName(req.fullName());
        }
        if (StringUtils.hasText(req.password())) {
            user.setPasswordHash(passwordEncoder.encode(req.password()));
        }
        return users.save(user);
    }

    @Transactional
    public void delete(Long id) {
        if (!users.existsById(id)) {
            throw new ApiException(404, "User not found");
        }
        users.deleteById(id);
    }
}
