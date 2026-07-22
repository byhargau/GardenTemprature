package com.garden.thermal.user;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Loads a user by username for Spring Security (login + token validation). */
@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    private final UserRepository users;

    public UserDetailsServiceImpl(UserRepository users) {
        this.users = users;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        return users.findByUsername(username)
            .map(u -> new AuthUser(u.getId(), u.getUsername(), u.getPasswordHash()))
            .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
    }
}
