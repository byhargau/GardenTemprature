package com.garden.thermal.user;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.garden.thermal.common.SecurityUtil;
import com.garden.thermal.user.dto.UpdateUserRequest;
import com.garden.thermal.user.dto.UserResponse;

import jakarta.validation.Valid;

/**
 * Self-service only: a user can view/update/delete their OWN account. There is
 * no cross-user listing (per-user data isolation).
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    public UserResponse me() {
        return UserResponse.from(userService.get(SecurityUtil.currentUserId()));
    }

    @PutMapping("/me")
    public UserResponse updateMe(@Valid @RequestBody UpdateUserRequest request) {
        return UserResponse.from(userService.update(SecurityUtil.currentUserId(), request));
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMe() {
        userService.delete(SecurityUtil.currentUserId());
        return ResponseEntity.noContent().build();
    }

    /** Rotate the device API key used by this user's sensors/firmware. */
    @PostMapping("/me/api-key")
    public UserResponse regenerateApiKey() {
        return UserResponse.from(userService.regenerateApiKey(SecurityUtil.currentUserId()));
    }
}
