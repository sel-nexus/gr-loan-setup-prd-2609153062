package com.demo.grportal.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.*;

/** Exercise transport bounds and synchronous consumers through the actual filter chain. */
class RequestSizeFilterTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void invalidLimitsRejectConstruction(int limit) {
        assertThatThrownBy(() -> new RequestSizeFilter(limit, mapper))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid request size limit.");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 65536, Integer.MAX_VALUE - 1})
    void validLimitsForwardAnExactLimitOrSmallerBody(int limit) throws Exception {
        var request = json(new byte[] {'0'});
        var response = new MockHttpServletResponse();
        new RequestSizeFilter(limit, mapper).doFilter(request, response, (forwarded, output) -> {
            assertThat(forwarded).isNotSameAs(request);
            assertThat(forwarded.getInputStream().readAllBytes()).containsExactly((byte) '0');
            ((MockHttpServletResponse) output).setStatus(202);
        });
        assertThat(response.getStatus()).isEqualTo(202);
    }

    @Test
    void readerDefaultsToUtf8AndReplaysTheBody() throws Exception {
        String text = "{\"name\":\"José 東京\"}";
        var request = json(text.getBytes(StandardCharsets.UTF_8));
        assertThat(request.getCharacterEncoding()).isNull();
        new RequestSizeFilter(64, mapper).doFilter(request, new MockHttpServletResponse(), (forwarded, output) -> {
            assertThat(forwarded.getReader().readLine()).isEqualTo(text);
            assertThat(forwarded.getReader().readLine()).isEqualTo(text);
        });
    }

    @Test
    void readerRespectsExplicitEncoding() throws Exception {
        String text = "{\"name\":\"José\"}";
        var request = json(text.getBytes(StandardCharsets.ISO_8859_1));
        request.setCharacterEncoding("ISO-8859-1");
        new RequestSizeFilter(64, mapper).doFilter(request, new MockHttpServletResponse(), (forwarded, output) ->
            assertThat(forwarded.getReader().readLine()).isEqualTo(text));
    }

    @Test
    void streamReportsReadinessAndExhaustionForSingleAndBulkReads() throws Exception {
        var request = json(new byte[] {'a', 'b', 'c'});
        new RequestSizeFilter(3, mapper).doFilter(request, new MockHttpServletResponse(), (forwarded, output) -> {
            ServletInputStream stream = forwarded.getInputStream();
            assertThat(stream.isReady()).isTrue();
            assertThat(stream.isFinished()).isFalse();
            assertThat(stream.read()).isEqualTo('a');
            byte[] bytes = new byte[4];
            assertThat(stream.read(bytes, 1, 2)).isEqualTo(2);
            assertThat(bytes).containsExactly((byte) 0, (byte) 'b', (byte) 'c', (byte) 0);
            assertThat(stream.isFinished()).isTrue();
            assertThat(stream.isReady()).isTrue();
            assertThat(stream.read()).isEqualTo(-1);
            assertThat(stream.read(bytes, 0, bytes.length)).isEqualTo(-1);
            assertThat(forwarded.getInputStream().readAllBytes()).containsExactly((byte) 'a', (byte) 'b', (byte) 'c');
        });
    }

    @Test
    void emptyStreamStartsFinished() throws Exception {
        new RequestSizeFilter(1, mapper).doFilter(json(new byte[0]), new MockHttpServletResponse(), (forwarded, output) -> {
            ServletInputStream stream = forwarded.getInputStream();
            assertThat(stream.isFinished()).isTrue();
            assertThat(stream.isReady()).isTrue();
            assertThat(stream.read()).isEqualTo(-1);
        });
    }

    @Test
    void asynchronousListenerIsRejectedWithoutConsumingTheBody() throws Exception {
        new RequestSizeFilter(1, mapper).doFilter(json(new byte[] {'0'}), new MockHttpServletResponse(), (forwarded, output) -> {
            ServletInputStream stream = forwarded.getInputStream();
            ReadListener listener = new ReadListener() {
                public void onDataAvailable() throws IOException { fail("Synchronous stream must not call listener"); }
                public void onAllDataRead() throws IOException { fail("Synchronous stream must not call listener"); }
                public void onError(Throwable error) { fail("Synchronous stream must not call listener"); }
            };
            assertThatThrownBy(() -> stream.setReadListener(listener))
                .isInstanceOf(IllegalStateException.class).hasMessage("Synchronous JSON request.");
            assertThat(stream.read()).isEqualTo('0');
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oversizedDeclaredAndUnknownLengthBodiesRejectWithoutCallingChain(boolean unknownLength) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/loans") {
            @Override public long getContentLengthLong() { return unknownLength ? -1 : super.getContentLengthLong(); }
        };
        request.setContentType("application/json");
        request.setContent("private-payload".getBytes(StandardCharsets.UTF_8));
        request.setAttribute(CorrelationFilter.ATTRIBUTE, "filter-test-correlation");
        var response = new MockHttpServletResponse();
        new RequestSizeFilter(3, mapper).doFilter(request, response, (forwarded, output) -> fail("Oversized body reached chain"));
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentType()).isEqualTo("application/json");
        assertThat(mapper.readTree(response.getContentAsByteArray())).isEqualTo(mapper.readTree(
            "{\"correlationId\":\"filter-test-correlation\",\"messages\":[{\"code\":\"REQUEST_TOO_LARGE\",\"field\":null,\"text\":\"Request body is too large.\"}]}"));
    }

    @Test
    void contextPathAndJsonSuffixStillApplyTheBound() throws Exception {
        var request = json(new byte[] {'a', 'b'});
        request.setContextPath("/portal");
        request.setRequestURI("/portal/api/loans");
        request.setContentType(" Application/Problem+JSON ; charset=UTF-8");
        var response = new MockHttpServletResponse();
        new RequestSizeFilter(1, mapper).doFilter(request, response, (forwarded, output) -> fail("Oversized suffix JSON reached chain"));
        assertThat(response.getStatus()).isEqualTo(413);
    }

    @Test
    void nonApiAndNonJsonRequestsPassUnchanged() throws Exception {
        for (String path : new String[] {"/api/loans", "/login"}) {
            for (String type : new String[] {null, "text/plain", "application/json"}) {
                if (path.equals("/api/loans") && "application/json".equals(type)) continue;
                var request = json(new byte[] {'a', 'b'});
                request.setRequestURI(path);
                request.setContentType(type);
                var response = new MockHttpServletResponse();
                new RequestSizeFilter(1, mapper).doFilter(request, response, (forwarded, output) -> {
                    assertThat(forwarded).isSameAs(request);
                    assertThat(forwarded.getInputStream().readAllBytes()).containsExactly((byte) 'a', (byte) 'b');
                    ((MockHttpServletResponse) output).setStatus(202);
                });
                assertThat(response.getStatus()).isEqualTo(202);
            }
        }
    }

    private MockHttpServletRequest json(byte[] body) {
        var request = new MockHttpServletRequest("POST", "/api/loans");
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }
}
