package com.demo.grportal.context;

import com.demo.grportal.config.MutableClock;
import com.demo.grportal.service.calendar.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Verify inclusive calendar policy, immutable seed, advancing clock and real protected sessions. */
@SpringBootTest(properties="test.security.cookie-contract=ContextCalendarTest") @AutoConfigureMockMvc
class ContextCalendarTest {
    @Autowired MutableClock clock;
    @Autowired BusinessDateProvider dates;
    @Autowired BusinessCalendarService calendar;
    @Autowired MockMvc mvc;
    /** Bootstrap production cookie/header credentials without mutating the cached CSRF repository. */
    private org.springframework.test.web.servlet.request.RequestPostProcessor realCsrf() throws Exception {
        var bootstrap = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk())
            .andExpect(cookie().exists("XSRF-TOKEN")).andReturn();
        var token = bootstrap.getResponse().getCookie("XSRF-TOKEN");
        return request -> { request.setCookies(token); request.addHeader("X-XSRF-TOKEN", token.getValue()); return request; };
    }

    @Autowired ObjectMapper mapper;
    /** Restore real time after each isolated override. */
    @AfterEach void restore() { clock.clearOverride(); }
    /** Construct a single authoritative snapshot from an offset or UTC instant. */
    private BusinessDateProvider.DateState at(String instant) {
        return new BusinessDateProvider(Clock.fixed(OffsetDateTime.parse(instant).toInstant(), ZoneOffset.UTC), calendar).current();
    }
    /** Prove every supplied reference boundary and the equivalent UTC representation. */
    @ParameterizedTest @CsvSource({
        "2026-09-25T15:59:59-04:00,false,,2026-09-25",
        "2026-09-25T16:00:00-04:00,true,2026-10-01,2026-10-02",
        "2026-10-01T23:59:59-04:00,true,2026-10-01,2026-10-02",
        "2026-10-02T00:00:00-04:00,false,,2026-10-02",
        "2026-11-25T15:59:59-05:00,false,,2026-11-25",
        "2026-11-25T16:00:00-05:00,true,2026-12-01,2026-12-02",
        "2026-11-25T16:05:00-05:00,true,2026-12-01,2026-12-02",
        "2026-12-01T23:59:59-05:00,true,2026-12-01,2026-12-02",
        "2026-12-02T00:00:00-05:00,false,,2026-12-02",
        "2027-03-25T15:59:59-04:00,false,,2027-03-25",
        "2027-03-25T16:00:00-04:00,true,2027-04-01,2027-04-02",
        "2027-04-01T23:59:59-04:00,true,2027-04-01,2027-04-02",
        "2027-04-02T00:00:00-04:00,false,,2027-04-02",
        "2026-12-26T16:00:00-05:00,true,2027-01-04,2027-01-05",
        "2027-01-04T23:59:59-05:00,true,2027-01-04,2027-01-05",
        "2027-01-05T00:00:00-05:00,false,,2027-01-05",
        "2026-07-26T16:00:00-04:00,true,2026-08-03,2026-08-04"
    })
    void references(String instant, boolean active, String release, String trade) {
        var expectedOffset = OffsetDateTime.parse(instant);
        var state = at(instant);
        assertThat(state.businessDate()).isEqualTo(expectedOffset.toLocalDate());
        assertThat(state.now()).isEqualTo(expectedOffset);
        assertThat(state.zone()).isEqualTo("America/New_York");
        assertThat(state.blackout()).isEqualTo(new BusinessDateProvider.Blackout(active,
            release == null ? null : LocalDate.parse(release), LocalDate.parse(trade)));
        assertThat(at(expectedOffset.toInstant().toString())).isEqualTo(state);
    }
    /** Enforce the literal inclusive end instant without silently extending to fractional seconds. */
    @Test void fractionalEndpoints() {
        assertThat(at("2026-11-25T20:59:59.999999999Z").blackout().active()).isFalse();
        assertThat(at("2026-12-02T04:59:59Z").blackout().active()).isTrue();
        assertThat(at("2026-12-02T04:59:59.000000001Z").blackout().active()).isFalse();
    }
    /** Convert UTC midnight, spring gap and fall overlap to the real New York offset. */
    @ParameterizedTest @CsvSource({
        "2026-11-26T00:00:00Z,2026-11-25T19:00:00-05:00,true",
        "2027-03-14T06:59:59Z,2027-03-14T01:59:59-05:00,false",
        "2027-03-14T07:00:00Z,2027-03-14T03:00:00-04:00,false",
        "2026-11-01T05:59:59Z,2026-11-01T01:59:59-04:00,true",
        "2026-11-01T06:00:00Z,2026-11-01T01:00:00-05:00,true",
        "2026-11-26T17:00:00Z,2026-11-26T12:00:00-05:00,true"
    })
    void utcAndDst(String instant, String local, boolean active) {
        var state=at(instant);
        assertThat(state.now()).isEqualTo(OffsetDateTime.parse(local));
        assertThat(state.businessDate()).isEqualTo(LocalDate.parse(local.substring(0,10)));
        assertThat(state.blackout().active()).isEqualTo(active);
    }
    /** Verify every supplied observed holiday and adjacent normal weekdays, not a subset. */
    @ParameterizedTest @ValueSource(strings={
        "2026-01-01","2026-01-19","2026-02-16","2026-04-03","2026-05-25","2026-06-19","2026-07-03","2026-09-07","2026-11-26","2026-12-25",
        "2027-01-01","2027-01-18","2027-02-15","2027-03-26","2027-05-31","2027-06-18","2027-07-05","2027-09-06","2027-11-25","2027-12-24"
    })
    void allHolidays(String value) {
        var date=LocalDate.parse(value);
        assertThat(calendar.isBusinessDay(date)).isFalse();
        assertThat(BusinessDateProvider.isBusinessDay(date)).isFalse();
        assertThat(calendar.isBusinessDay(calendar.onOrAfter(date))).isTrue();
        assertThat(calendar.onOrAfter(date)).isAfter(date);
    }
    /** Keep calendar business date unrolled but reject weekend trade dates. */
    @Test void weekendsAndNormalDays() {
        assertThat(calendar.isBusinessDay(null)).isFalse();
        for(var day:List.of("2026-09-05","2026-09-06")) assertThat(calendar.isBusinessDay(LocalDate.parse(day))).isFalse();
        assertThat(calendar.onOrAfter(LocalDate.parse("2026-09-05"))).isEqualTo(LocalDate.parse("2026-09-08"));
        assertThat(calendar.isBusinessDay(LocalDate.parse("2026-11-25"))).isTrue();
        assertThat(at("2026-09-06T17:00:00Z").businessDate()).isEqualTo(LocalDate.parse("2026-09-06"));
    }
    /** Reject bad seed structure, strict invalid dates, duplicates and weekend grouping. */
    @ParameterizedTest @ValueSource(strings={"missing","extra","count","duplicate","invalid","nonIso","wrongYear","weekend","number","null"})
    void invalidSeed(String fault) throws Exception {
        ObjectNode seed;
        try(var input=new ClassPathResource("stub-data/nyse-holidays.json").getInputStream()) {seed=(ObjectNode)mapper.readTree(input);}
        var entries=seed.withArray("2026");
        switch(fault) {
            case "missing" -> seed.remove("2027");
            case "extra" -> seed.put("2028", "bad");
            case "count" -> entries.remove(0);
            case "duplicate" -> entries.set(0, entries.get(1));
            case "invalid" -> entries.set(0,mapper.getNodeFactory().textNode("2026-02-30"));
            case "nonIso" -> entries.set(0,mapper.getNodeFactory().textNode("2026-1-1"));
            case "wrongYear" -> entries.set(0,mapper.getNodeFactory().textNode("2027-01-01"));
            case "weekend" -> entries.set(0,mapper.getNodeFactory().textNode("2026-01-03"));
            case "number" -> entries.set(0,mapper.getNodeFactory().numberNode(1));
            case "null" -> entries.set(0,mapper.getNodeFactory().nullNode());
        }
        assertThatThrownBy(()->new BusinessCalendarService(new ByteArrayInputStream(seed.toString().getBytes(StandardCharsets.UTF_8))))
            .hasMessage("Invalid packaged calendar.").hasNoCause();
        assertThat(calendar.isBusinessDay(LocalDate.parse("2026-01-01"))).isFalse();
    }
    /** Prove real fallback advances, overrides freeze, reset resumes and zone cannot drift. */
    @Test void mutableClockFallbackOverrideAndReset() {
        var fallback=new MutableClock();
        var before=Clock.systemUTC().instant(); var actual=fallback.instant(); var after=Clock.systemUTC().instant();
        assertThat(actual).isBetween(before,after);
        assertThat(fallback.getZone()).isEqualTo(BusinessDateProvider.ZONE);
        assertThat(fallback.withZone(ZoneOffset.UTC)).isSameAs(fallback);
        var source=new MutableClock(Clock.fixed(Instant.parse("2026-11-25T20:00:00Z"),ZoneOffset.UTC));
        var controlled=new MutableClock(source);
        source.setOverride(Instant.parse("2026-11-25T21:00:00Z"));
        assertThat(controlled.instant()).isEqualTo(source.instant());
        controlled.setOverride(Instant.parse("2027-03-25T20:00:00Z"));
        assertThat(controlled.instant()).isEqualTo(Instant.parse("2027-03-25T20:00:00Z"));
        controlled.clearOverride(); assertThat(controlled.instant()).isEqualTo(source.instant());
        assertThatThrownBy(()->controlled.setOverride(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(()->controlled.withZone(null)).isInstanceOf(NullPointerException.class);
    }
    /** Enforce inclusive minus-sixty/plus-thirty calendar days and blackout forced date. */
    @Test void reusableTradeDateValidation() {
        var state=at("2026-11-18T17:00:00Z");
        for(var day:List.of("2026-09-21","2026-11-18","2026-12-18")) assertThat(calendar.isValidTradeDate(LocalDate.parse(day),state)).isTrue();
        // Choose a snapshot with business-day endpoints exactly sixty before and thirty after.
        state=at("2026-11-17T17:00:00Z");
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-09-18"),state)).isTrue();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-12-17"),state)).isTrue();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-09-11"),state)).isFalse();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-12-18"),state)).isFalse();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-11-26"),state)).isFalse();
        assertThat(calendar.isValidTradeDate(null,state)).isFalse();
        var blackout=at("2026-11-25T21:05:00Z");
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-12-02"),blackout)).isTrue();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-12-01"),blackout)).isFalse();
        assertThat(calendar.isValidTradeDate(LocalDate.parse("2026-12-03"),blackout)).isFalse();
    }
    /** Authenticate each configured account and verify the exact date contract including metadata. */
    @ParameterizedTest @ValueSource(strings={"ana.analyst","tom.lead","sam.support","vic.viewer"})
    void exactApiAllSessions(String id) throws Exception {
        clock.setOverride(Instant.parse("2026-11-25T21:05:00Z"));
        var session=(MockHttpSession)mvc.perform(post("/api/auth/login").with(realCsrf()).contentType("application/json")
            .content("{\"userId\":\""+id+"\",\"password\":\"demo\"}")).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        var response=mvc.perform(get("/api/business-date").session(session).header("X-Correlation-Id","calendar-proof"))
            .andExpect(status().isOk()).andExpect(header().string("X-Correlation-Id","calendar-proof"))
            .andExpect(header().string("Cache-Control","no-store, private"))
            .andExpect(jsonPath("$.businessDate").value("2026-11-25"))
            .andExpect(jsonPath("$.now").value("2026-11-25T16:05:00-05:00"))
            .andExpect(jsonPath("$.zone").value("America/New_York"))
            .andExpect(jsonPath("$.blackoutActive").value(true))
            .andExpect(jsonPath("$.blackoutReleaseDate").value("2026-12-01"))
            .andExpect(jsonPath("$.correlationId").value("calendar-proof")).andReturn().getResponse();
        var fields=new ArrayList<String>();mapper.readTree(response.getContentAsString()).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("businessDate","now","zone","blackoutActive","blackoutReleaseDate","correlationId");
        clock.setOverride(Instant.parse("2026-12-02T05:00:00Z"));
        var outside=mvc.perform(get("/api/business-date").session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.businessDate").value("2026-12-02")).andExpect(jsonPath("$.blackoutActive").value(false))
            .andExpect(jsonPath("$.blackoutReleaseDate").isEmpty()).andReturn().getResponse();
        assertThat(mapper.readTree(outside.getContentAsString()).get("correlationId").asText()).isEqualTo(outside.getHeader("X-Correlation-Id"));
        mvc.perform(post("/api/auth/logout").session(session).with(realCsrf())).andExpect(status().isOk());
        mvc.perform(get("/api/business-date").session(session)).andExpect(status().isUnauthorized());
    }
    /** Deny anonymous calendar, expose only safe login date via CSRF and preserve cookie bootstrap. */
    @Test void anonymousAndBootstrap() throws Exception {
        clock.setOverride(Instant.parse("2026-11-26T00:00:00Z"));
        var denied=mvc.perform(get("/api/business-date").header("X-Correlation-Id","anonymous-proof"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.correlationId").value("anonymous-proof"))
            .andExpect(jsonPath("$.messages[0].code").value("AUTH_REQUIRED")).andReturn().getResponse();
        assertThat(denied.getContentAsString()).doesNotContain("businessDate","blackoutActive");
        var result=mvc.perform(get("/api/auth/csrf").header("X-Correlation-Id","login-date-proof"))
            .andExpect(status().isOk()).andExpect(cookie().exists("XSRF-TOKEN"))
            .andExpect(jsonPath("$.businessDate").value("2026-11-25"))
            .andExpect(jsonPath("$.correlationId").value("login-date-proof")).andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
        var fields=new ArrayList<String>();mapper.readTree(result.getResponse().getContentAsString()).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("token","businessDate","correlationId");
        mvc.perform(get("/api/business-date").with(user("authenticated-without-roles"))).andExpect(status().isOk());
    }
}
