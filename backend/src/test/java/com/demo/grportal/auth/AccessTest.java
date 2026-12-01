package com.demo.grportal.auth;

import java.util.List;
import jakarta.servlet.http.Cookie;
import com.demo.grportal.service.auth.AuthService;
import com.demo.grportal.api.auth.LoginRequest;
import com.demo.grportal.config.SecurityConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Exercise real configured authentication, session persistence and fail-closed security boundaries. */
@SpringBootTest(properties="test.security.cookie-contract=AccessTest")
@AutoConfigureMockMvc
class AccessTest {
    @Autowired MockMvc mvc;
    /** Bootstrap production cookie/header credentials without mutating the cached CSRF repository. */
    private org.springframework.test.web.servlet.request.RequestPostProcessor realCsrf() throws Exception {
        var bootstrap = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
            .andExpect(cookie().exists("XSRF-TOKEN")).andReturn();
        var token = bootstrap.getResponse().getCookie("XSRF-TOKEN");
        return request -> { request.setCookies(token); request.addHeader("X-XSRF-TOKEN", token.getValue()); return request; };
    }

    @Autowired AuthService service;
    @Autowired ObjectMapper mapper;

    /** Clear security context between direct service cases. */
    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

    /** Verify every configured account returns its exact flat identity and saved roles. */
    @ParameterizedTest
    @CsvSource({"ana.analyst,Ana Analyst,LOAN_SETUP", "tom.lead,Tom Lead,LOAN_SETUP",
                "sam.support,Sam Support,LOAN_SUPPORT", "vic.viewer,Vic Viewer,NONE"})
    void allAccountsLoginAndRestore(String id, String name, String extra) throws Exception {
        var result = mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json")
                .header("X-Correlation-Id", "access-case").content(mapper.writeValueAsString(new LoginRequest(id, "demo"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(id))
            .andExpect(jsonPath("$.displayName").value(name)).andExpect(jsonPath("$.user").doesNotExist())
            .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.correlationId").value("access-case"))
            .andExpect(header().string("X-Correlation-Id", "access-case")).andReturn();
        List<String> expected = extra.equals("NONE") ? List.of("PORTAL_VIEW") : List.of("PORTAL_VIEW", extra);
        assertThat(mapper.readTree(result.getResponse().getContentAsString()).get("roles"))
            .isEqualTo(mapper.valueToTree(expected));
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNotNull();
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.displayName").value(name));
        assertThat(service.authenticate(id, "demo").roles()).containsExactlyElementsOf(expected);
    }

    /** Reject unknown identifiers and wrong passwords identically without creating a session. */
    @ParameterizedTest
    @CsvSource({"ana.analyst,wrong", "unknown,demo", "ANA.ANALYST,demo", "ana.analyst,' demo'"})
    void invalidCredentialsAreGeneric(String id, String password) throws Exception {
        var result = mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json")
                .content(mapper.writeValueAsString(new LoginRequest(id, password))))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.messages[0].text").value("Invalid user ID or password."))
            .andExpect(jsonPath("$.correlationId").isNotEmpty()).andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThatThrownBy(() -> service.authenticate(id, password)).isInstanceOf(BadCredentialsException.class);
    }

    /** Ensure malformed, omitted, oversized, null and unrecognized fields never echo submitted secrets. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"userId\":null,\"password\":\"demo\"}", "{\"userId\":\"ana.analyst\",\"password\":\"\"}",
        "{\"userId\":\"ana.analyst\",\"password\":\"demo\",\"roles\":[\"LOAN_SUPPORT\"]}", "not-json"})
    void malformedInputHasSafeBadRequest(String body) throws Exception {
        mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json").content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].text").value("Invalid request."))
            .andExpect(jsonPath("$.exception").doesNotExist());
    }
    /** Reject credential inputs above both transport bounds. */
    @Test void oversizedInputIsBounded() throws Exception {
        for (var body : List.of(new LoginRequest("a".repeat(81), "demo"), new LoginRequest("ana.analyst", "a".repeat(129)))) {
            mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json").content(mapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        }
    }
    /** Materialize a public readable token and require the actual cookie/header pair on login. */
    @Test void realCookieCsrfBootstrapAndRotation() throws Exception {
        MvcResult bootstrap = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
            .andExpect(cookie().httpOnly("XSRF-TOKEN", false)).andReturn();
        Cookie token = bootstrap.getResponse().getCookie("XSRF-TOKEN");
        assertThat(token).isNotNull();
        assertThat(mapper.readTree(bootstrap.getResponse().getContentAsString()).get("token").asText()).isEqualTo(token.getValue());
        var logged = mvc.perform(post("/api/auth/login").cookie(token).header("X-XSRF-TOKEN", token.getValue())
            .contentType("application/json").content("{\"userId\":\"ana.analyst\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn();
        assertThat(logged.getResponse().getHeaders("Set-Cookie")).anyMatch(v -> v.contains("XSRF-TOKEN=") && v.contains("Max-Age=0"));
        mvc.perform(post("/api/auth/login").cookie(token).header("X-XSRF-TOKEN", "wrong")
            .contentType("application/json").content("{}")) .andExpect(status().isForbidden());
    }
    /** Deny unsafe requests with missing or invalid CSRF, including anonymous login. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/login", "/api/auth/logout", "/api/loans"})
    void missingCsrfIsForbidden(String path) throws Exception {
        mvc.perform(post(path).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].text").value("Access denied."))
            .andExpect(header().string("Cache-Control", "no-store, private"));
    }
    /** End the authenticated session and prove it cannot authorize a subsequent request. */
    @Test void logoutInvalidatesAndAnonymousMeIsUnauthorized() throws Exception {
        var logged = mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json")
            .content("{\"userId\":\"ana.analyst\",\"password\":\"demo\"}")).andReturn();
        var session = (MockHttpSession) logged.getRequest().getSession(false);
        mvc.perform(post("/api/auth/logout").session(session).with(realCsrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.correlationId").isNotEmpty());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").with(realCsrf())).andExpect(status().isUnauthorized());
    }
    /** Rotate a pre-existing session identifier before retaining authentication. */
    @Test void loginPreventsSessionFixation() throws Exception {
        var session = new MockHttpSession(); String old = session.getId();
        mvc.perform(post("/api/auth/login").session(session).with(realCsrf()).contentType("application/json")
            .content("{\"userId\":\"vic.viewer\",\"password\":\"demo\"}")).andExpect(status().isOk());
        assertThat(session.getId()).isNotEqualTo(old);
    }
    /** Reject unauthenticated protected routes before their future resource lookup. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/me", "/api/business-date", "/api/contracts", "/api/contracts/X/loan-context", "/api/loans/X/audit", "/api/demo/disbursements"})
    void protectedReadsRequireSession(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.messages[0].text").value("Authentication required."));
    }
    /** Restrict setup/replay and unlisted routes while allowing approved operational metrics roles. */
    @Test void futureRoleMatrixFailsClosed() throws Exception {
        mvc.perform(get("/api/contracts/X/loan-context").with(user("vic.viewer").roles("PORTAL_VIEW"))) .andExpect(status().isForbidden());
        mvc.perform(post("/api/loans").with(realCsrf()).with(user("sam.support").roles("PORTAL_VIEW", "LOAN_SUPPORT"))) .andExpect(status().isForbidden());
        mvc.perform(post("/api/loans/X/disbursement/replay").with(realCsrf()).with(user("ana.analyst").roles("LOAN_SETUP"))) .andExpect(status().isForbidden());
        mvc.perform(get("/api/loans/X/audit").with(user("vic.viewer").roles("PORTAL_VIEW"))) .andExpect(status().isForbidden());
        mvc.perform(get("/api/contracts").with(user("other").roles("LOAN_SUPPORT"))) .andExpect(status().isForbidden());
        mvc.perform(get("/api/unlisted").with(user("ana.analyst").roles("LOAN_SETUP"))) .andExpect(status().isForbidden());
        for (String role : List.of("LOAN_SETUP", "LOAN_SUPPORT")) {
            mvc.perform(get("/actuator/metrics").with(user("operator").roles(role)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.names").isArray());
        }
        mvc.perform(get("/actuator/metrics").with(user("vic.viewer").roles("PORTAL_VIEW")))
            .andExpect(status().isForbidden());
    }
    /** Echo valid correlation, generate absent or unsafe correlation, and never leave MDC behind. */
    @Test void correlationsAndCachesAreSafe() throws Exception {
        for (String supplied : List.of("request-123", "x".repeat(129), "unsafe value")) {
            var result = mvc.perform(get("/api/auth/me").header("X-Correlation-Id", supplied))
                .andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store, private")).andReturn();
            String id = result.getResponse().getHeader("X-Correlation-Id");
            assertThat(mapper.readTree(result.getResponse().getContentAsString()).get("correlationId").asText()).isEqualTo(id);
            if (supplied.equals("request-123")) { assertThat(id).isEqualTo(supplied); }
            else { assertThat(id).matches("[a-f0-9-]{36}"); }
            assertThat(org.slf4j.MDC.get("correlationId")).isNull();
        }
    }
    /** Exercise current identity failures and prove off-profile configuration has no accounts. */
    @Test void serviceRejectsAnonymousRemovedAndMissingCredentials() {
        assertThatThrownBy(() -> service.authenticate(null, null)).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.current(null)).isInstanceOf(BadCredentialsException.class);
        var anonymous = new AnonymousAuthenticationToken("key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertThatThrownBy(() -> service.current(anonymous)).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.current(UsernamePasswordAuthenticationToken.unauthenticated("ana.analyst", null))).isInstanceOf(BadCredentialsException.class);
        var removed = UsernamePasswordAuthenticationToken.authenticated("removed", null, List.of());
        assertThatThrownBy(() -> service.current(removed)).isInstanceOf(BadCredentialsException.class);
        var authenticated = UsernamePasswordAuthenticationToken.authenticated("tom.lead", null, List.of());
        assertThat(service.current(authenticated).displayName()).isEqualTo("Tom Lead");
        var config = new SecurityConfig();
        var empty = new AuthService(new AuthService.Accounts(null), config.securityContextRepository(), config.sessionAuthenticationStrategy(config.csrfRepository()));
        assertThatThrownBy(() -> empty.authenticate("ana.analyst", "demo")).isInstanceOf(BadCredentialsException.class);
        assertThat(new LoginRequest("secret-user", "secret-password").toString()).doesNotContain("secret");
    }
    /** Exercise direct service session operations with real servlet request and repository state. */
    @Test void serviceLoginLogoutAndInvalidLoginDoNotLeakContext() {
        var request = new MockHttpServletRequest(); var response = new MockHttpServletResponse();
        assertThatThrownBy(() -> service.login("unknown", "demo", request, response)).isInstanceOf(BadCredentialsException.class);
        assertThat(request.getSession(false)).isNull();
        var user = service.login("ana.analyst", "demo", request, response);
        assertThat(user.displayName()).isEqualTo("Ana Analyst");
        var session = (MockHttpSession) request.getSession(false);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getCredentials()).isNull();
        service.logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        service.logout(new MockHttpServletRequest(), new MockHttpServletResponse(), null);
    }
}
