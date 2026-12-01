package com.demo.grportal.api.auth;

import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import com.demo.grportal.config.CorrelationFilter;
import com.demo.grportal.service.auth.AuthService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

/** Expose a small flat session API and a safe public CSRF bootstrap. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService service;
    private final com.demo.grportal.service.calendar.BusinessDateProvider dates;
    /** Inject session operations rather than embedding credential policy in routes. */
    public AuthController(AuthService service, com.demo.grportal.service.calendar.BusinessDateProvider dates) { this.service = service; this.dates = dates; }
    /** Return a nonsecret flat identity with the response correlation. */
    public record Identity(String userId, String displayName, List<String> roles, String correlationId) {}

    /** Materialize the deferred CSRF cookie before the first anonymous login mutation. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token, HttpServletRequest request) {
        return Map.of("token", token.getToken(), "correlationId", correlation(request), "businessDate", dates.current().businessDate().toString());
    }

    /** Authenticate bounded credentials and save a session using the configured strategy. */
    @PostMapping("/login")
    public Identity login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
                          HttpServletResponse response) {
        return identity(service.login(body.userId(), body.password(), request, response), request);
    }

    /** Return the configured identity for an authenticated session. */
    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public Identity me(Authentication authentication, HttpServletRequest request) {
        return identity(service.current(authentication), request);
    }

    /** Invalidate the session and remove the readable CSRF cookie. */
    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    public Map<String, String> logout(Authentication authentication, HttpServletRequest request,
                                     HttpServletResponse response) {
        service.logout(request, response, authentication);
        var cookie = new jakarta.servlet.http.Cookie("XSRF-TOKEN", "");
        cookie.setPath("/");
        cookie.setMaxAge(0);
        response.addCookie(cookie);
        return Map.of("correlationId", correlation(request));
    }

    /** Attach response metadata without nesting the identity. */
    private Identity identity(AuthService.User user, HttpServletRequest request) {
        return new Identity(user.userId(), user.displayName(), user.roles(), correlation(request));
    }
    /** Read the identifier established before the security filter chain. */
    private String correlation(HttpServletRequest request) {
        return (String) request.getAttribute(CorrelationFilter.ATTRIBUTE);
    }
}
