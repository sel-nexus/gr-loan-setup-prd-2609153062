package com.demo.grportal.service.auth;

import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;

/** Authenticate only configured demo accounts and persist explicit session security contexts. */
@Service
@EnableConfigurationProperties(AuthService.Accounts.class)
public class AuthService {
    /** Bind demonstration accounts only when their profile contributes configuration. */
    @ConfigurationProperties(prefix = "demo")
    public record Accounts(List<Account> users) {}
    /** Hold configured demo credentials without exposing them through diagnostic output. */
    public record Account(String id, String password, String name, List<String> roles) {
        /** Redact credential configuration from incidental logging. */
        @Override public String toString() { return "Account[redacted]"; }
    }
    /** Carry only nonsecret identity fields to the API. */
    public record User(String userId, String displayName, List<String> roles) {}
    /** Keep a salted credential verifier alongside its immutable public identity. */
    private record Credential(User user, String hash) {}

    private final List<Credential> credentials;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String dummyHash = encoder.encode("non-account-dummy");
    private final SecurityContextRepository repository;
    private final SessionAuthenticationStrategy strategy;

    /** Snapshot configured identities and hash passwords once at application startup. */
    public AuthService(Accounts accounts, SecurityContextRepository repository,
                       SessionAuthenticationStrategy strategy) {
        this.repository = repository;
        this.strategy = strategy;
        this.credentials = accounts.users() == null ? List.of() : accounts.users().stream()
                .map(a -> new Credential(new User(a.id(), a.name(), List.copyOf(a.roles())),
                        encoder.encode(a.password()))) .toList();
    }

    /** Validate credentials without revealing whether the account exists.
     * Raises: BadCredentialsException when either credential is invalid.
     */
    public User authenticate(String userId, String password) {
        Credential match = credentials.stream().filter(c -> c.user().userId().equals(userId))
                .findFirst().orElse(null);
        boolean valid = encoder.matches(password == null ? "" : password,
                match == null ? dummyHash : match.hash());
        if (match == null || !valid) {
            throw new BadCredentialsException("Invalid user ID or password.");
        }
        return match.user();
    }

    /** Rotate an existing session, refresh CSRF state, and save the authenticated context. */
    public User login(String userId, String password, HttpServletRequest request,
                      HttpServletResponse response) {
        User user = authenticate(userId, password);
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                user.userId(), null, user.roles().stream()
                        .map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
        strategy.onAuthentication(authentication, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        repository.saveContext(context, request, response);
        return user;
    }

    /** Resolve the current configured identity, rejecting anonymous or removed users. */
    public User current(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new BadCredentialsException("Authentication required.");
        }
        return credentials.stream().map(Credential::user)
                .filter(u -> u.userId().equals(authentication.getName())).findFirst()
                .orElseThrow(() -> new BadCredentialsException("Authentication required."));
    }

    /** Invalidate the servlet session and clear the saved and thread-local contexts. */
    public void logout(HttpServletRequest request, HttpServletResponse response,
                       Authentication authentication) {
        var handler = new SecurityContextLogoutHandler();
        handler.setSecurityContextRepository(repository);
        handler.logout(request, response, authentication);
    }
}
