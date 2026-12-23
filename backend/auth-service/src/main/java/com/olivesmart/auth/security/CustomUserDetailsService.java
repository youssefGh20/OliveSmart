package com.olivesmart.auth.security;

import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.repository.UserRepository;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * Loads human accounts by normalized email while setting the Spring Security principal name
 * to the immutable user UUID so sub claims and persisted authorizations never drift on email change.
 */
@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    public CustomUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public UserDetails loadUserByUsername(String rawEmail) throws UsernameNotFoundException {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new UsernameNotFoundException("Invalid credentials");
        }
        String normalizedEmail = rawEmail.trim().toLowerCase(Locale.ROOT);
        UserEntity user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));

        List<GrantedAuthority> authorities = user.getRoles().stream()
                .map(RoleEntity::getName)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(role.toAuthority()))
                .toList();

        // Standard Spring Security User class is allowlisted by JdbcOAuth2AuthorizationService.
        return User.withUsername(user.getId().toString())
                .password(user.getPasswordHash())
                .disabled(!user.isEnabled())
                .accountExpired(false)
                .accountLocked(false)
                .credentialsExpired(false)
                .authorities(authorities)
                .build();
    }
}
