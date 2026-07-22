package com.garden.thermal.user.dto;

/** Returned by login/register: the bearer token plus the authenticated user. */
public record LoginResponse(String token, UserResponse user) {
}
