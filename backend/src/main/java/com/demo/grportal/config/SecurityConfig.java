package com.demo.grportal.config;

import java.io.IOException;
import java.util.List;
import com.demo.grportal.api.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/** Fail closed on API routes and retain same-origin session and CSRF protection. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    /** Share the readable token cookie contract with Angular's built-in XSRF support. */
    @Bean
    public CookieCsrfTokenRepository csrfRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    /** Persist authentication in the servlet session rather than requiring a bearer token. */
    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Prevent fixation and rotate the CSRF token when authentication changes. */
    @Bean
    public SessionAuthenticationStrategy sessionAuthenticationStrategy(CookieCsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrf)));
    }

    /** Match specific privileged operations before their broader read-only resource paths. */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper,
            SecurityContextRepository contexts, CookieCsrfTokenRepository csrf) throws Exception {
        http.securityContext(c -> c.securityContextRepository(contexts).requireExplicitSave(true))
            .csrf(c -> c.csrfTokenRepository(csrf)
                    .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET, "/api/auth/csrf", "/api/health", "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                .requestMatchers("/api/auth/me", "/api/auth/logout", "/api/business-date", "/api/demo/**").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/contracts/*/loan-context").hasRole("LOAN_SETUP")
                .requestMatchers(HttpMethod.POST, "/api/loans").hasRole("LOAN_SETUP")
                .requestMatchers(HttpMethod.POST, "/api/loans/*/disbursement/replay").hasRole("LOAN_SUPPORT")
                .requestMatchers(HttpMethod.GET, "/api/loans/*", "/api/loans/*/audit").hasAnyRole("LOAN_SETUP", "LOAN_SUPPORT")
                .requestMatchers(HttpMethod.GET, "/api/contracts", "/api/contracts/*", "/api/activity").hasRole("PORTAL_VIEW")
                .requestMatchers(HttpMethod.GET, "/actuator/info").hasRole("PORTAL_VIEW")
                .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/loan.status.count",
                    "/actuator/metrics/loan.disbursement.trigger.latency", "/actuator/metrics/loan.disbursement.failed",
                    "/actuator/metrics/loan.created.stale.count").hasAnyRole("LOAN_SETUP", "LOAN_SUPPORT")
                .requestMatchers("/api/**", "/actuator/**").denyAll()
                .anyRequest().permitAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((r, s, ex) -> write(mapper, r, s, 401, "AUTH_REQUIRED", "Authentication required."))
                .accessDeniedHandler((r, s, ex) -> {
                    boolean loan = !(ex instanceof CsrfException)
                            && (r.getRequestURI().substring(r.getContextPath().length()).startsWith("/api/loans")
                                || r.getRequestURI().substring(r.getContextPath().length()).matches("/api/contracts/[^/]+/loan-context"));
                    write(mapper, r, s, 403, loan ? "MSG-02" : "ACCESS_DENIED",
                            loan ? "You do not have access to Loan transactions. Contact your team lead." : "Access denied.");
                }))
            .formLogin(f -> f.disable()).httpBasic(b -> b.disable()).logout(l -> l.disable());
        return http.build();
    }

    /** Serialize a fixed public failure without exposing exception details. */
    private static void write(ObjectMapper mapper, HttpServletRequest request,
            HttpServletResponse response, int status, String code, String text) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), ApiError.of(request, code, text));
    }
}
