package com.demo.grportal.auth;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Verify role decisions through real login sessions and the production security filter. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(NavigationTest.Destinations.class)
class NavigationTest {
    private static final String DENIED = "You do not have access to Loan transactions. Contact your team lead.";
    @Autowired MockMvc mvc;

    /** Create an actual configured session rather than injecting role claims. */
    private MockHttpSession login(String id) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
            .contentType("application/json").content("{\"userId\":\"" + id + "\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    /** Prove setup roles reach handlers while support and viewer receive genuine denial. */
    @ParameterizedTest
    @ValueSource(strings = {"ana.analyst", "tom.lead", "sam.support", "vic.viewer"})
    void setupMatrix(String id) throws Exception {
        var session = login(id);
        boolean setup = id.equals("ana.analyst") || id.equals("tom.lead");
        var context = mvc.perform(get("/api/contracts/GR1000001/loan-context").session(session));
        var submit = mvc.perform(post("/api/loans").session(session).with(csrf()));
        if (setup) {
            context.andExpect(status().isOk()).andExpect(jsonPath("$.destination").value("context"));
            submit.andExpect(status().isAccepted()).andExpect(jsonPath("$.destination").value("submit"));
        } else {
            context.andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("MSG-02"))
                .andExpect(jsonPath("$.messages[0].text").value(DENIED));
            submit.andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].text").value(DENIED));
            mvc.perform(get("/api/contracts/UNKNOWN/loan-context").session(session))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].text").value(DENIED));
        }
        mvc.perform(get("/api/contracts/GR1000001").session(session))
            .andExpect(status().isOk()).andExpect(jsonPath("$.destination").value("inquiry"));
    }
    /** Restrict replay to support and status/audit to setup or support. */
    @ParameterizedTest
    @ValueSource(strings = {"ana.analyst", "tom.lead", "sam.support", "vic.viewer"})
    void supportMatrix(String id) throws Exception {
        var session = login(id);
        mvc.perform(post("/api/loans/REF/disbursement/replay").session(session).with(csrf()))
            .andExpect(status().is(id.equals("sam.support") ? 200 : 403));
        for (var path : new String[]{"/api/loans/REF", "/api/loans/REF/audit"}) {
            mvc.perform(get(path).session(session)).andExpect(status().is(id.equals("vic.viewer") ? 403 : 200));
        }
    }
    /** Keep anonymous denial distinct from role errors and preserve generic CSRF failures. */
    @Test void anonymousCsrfAndCorrelation() throws Exception {
        mvc.perform(get("/api/contracts/GR1000001/loan-context"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.messages[0].code").value("AUTH_REQUIRED"));
        mvc.perform(post("/api/loans").with(csrf())).andExpect(status().isUnauthorized());
        var session = login("sam.support");
        mvc.perform(post("/api/loans").session(session)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.messages[0].text").value("Access denied."));
        mvc.perform(post("/api/loans").session(session).with(csrf().useInvalidToken()))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.messages[0].code").value("ACCESS_DENIED"));
        mvc.perform(post("/api/loans").session(session).with(csrf()).header("X-Correlation-Id", "navigation-denied"))
            .andExpect(status().isForbidden()).andExpect(header().string("X-Correlation-Id", "navigation-denied"))
            .andExpect(header().string("Cache-Control", "no-store, private"))
            .andExpect(jsonPath("$.correlationId").value("navigation-denied"))
            .andExpect(jsonPath("$.messages[0].text").value(DENIED));
    }
    /** Supply test-only destinations so allowed requests cannot pass merely by returning not-found. */
    @TestConfiguration static class Destinations {
        /** Register a test-only HTTP handler behind production authorization. */
        @Bean Probe probe() { return new Probe(); }
    }
    /** Expose no production resources or business behavior. */
    @RestController static class Probe {
        /** Identify the allowed context destination. */
        @GetMapping("/api/contracts/{number}/loan-context") Map<String,String> context() { return Map.of("destination", "context"); }
        /** Identify the allowed inquiry destination. */
        @GetMapping("/api/contracts/{number}") Map<String,String> inquiry() { return Map.of("destination", "inquiry"); }
        /** Identify an allowed setup request. */
        @PostMapping("/api/loans") @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
        Map<String,String> submit() { return Map.of("destination", "submit"); }
        /** Identify the allowed support destination. */
        @PostMapping("/api/loans/{ref}/disbursement/replay") Map<String,String> replay() { return Map.of("destination", "replay"); }
        /** Identify allowed loan reads. */
        @GetMapping({"/api/loans/{ref}", "/api/loans/{ref}/audit"}) Map<String,String> read() { return Map.of("destination", "read"); }
    }
}
