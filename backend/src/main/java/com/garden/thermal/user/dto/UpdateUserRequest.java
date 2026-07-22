package com.garden.thermal.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/** All fields optional: only non-null values are applied (partial update). */
public record UpdateUserRequest(
        @Email String email,
        @Size(max = 120) String fullName,
        @Size(min = 8, max = 100) String password) {
}
