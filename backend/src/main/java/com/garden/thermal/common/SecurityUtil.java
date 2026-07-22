package com.garden.thermal.common;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.garden.thermal.user.AuthUser;

/** Helpers to read the currently-authenticated user from the SecurityContext. */
public final class SecurityUtil {

    private SecurityUtil() {
    }

    /** @return the logged-in user's id, or throws 401 if not authenticated. */
    public static Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthUser user) {
            return user.getId();
        }
        throw new ApiException(401, "Authentication required");
    }
}
