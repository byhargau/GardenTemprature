package com.garden.thermal.user.dto;

import java.time.Instant;

import com.garden.thermal.user.User;

/**
 * User view returned to the owner themselves. Includes the device {@code apiKey}
 * so the user can configure their sensors/firmware; never exposes the password.
 */
public record UserResponse(Long id, String username, String email, String fullName,
        String apiKey, Instant createdAt) {
    public static UserResponse from(User u) {
        return new UserResponse(u.getId(), u.getUsername(), u.getEmail(), u.getFullName(),
                u.getApiKey(), u.getCreatedAt());
    }
}
