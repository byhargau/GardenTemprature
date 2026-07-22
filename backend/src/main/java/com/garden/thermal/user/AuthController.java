package com.garden.thermal.user;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.garden.thermal.config.JwtService;
import com.garden.thermal.user.dto.LoginRequest;
import com.garden.thermal.user.dto.LoginResponse;
import com.garden.thermal.user.dto.RegisterRequest;
import com.garden.thermal.user.dto.UserResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwt;

    public AuthController(UserService userService, AuthenticationManager authenticationManager,
            JwtService jwt) {
        this.userService = userService;
        this.authenticationManager = authenticationManager;
        this.jwt = jwt;
    }

    /**
     * User Registration Flow: create the account and immediately return a token
     * (auto-login) so the frontend can proceed straight to the user's data.
     */
    @PostMapping("/register")
    public ResponseEntity<LoginResponse> register(@Valid @RequestBody RegisterRequest request) {
        User created = userService.register(request);
        String token = jwt.generate(created.getId(), created.getUsername());
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(new LoginResponse(token, UserResponse.from(created)));
    }

    /** Verify credentials and issue a JWT bearer token. */
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        authenticationManager.authenticate(
            new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        User user = userService.getByUsername(request.username());
        String token = jwt.generate(user.getId(), user.getUsername());
        return new LoginResponse(token, UserResponse.from(user));
    }
}
