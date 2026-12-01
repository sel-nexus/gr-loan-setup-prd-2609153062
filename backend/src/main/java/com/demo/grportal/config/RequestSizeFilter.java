package com.demo.grportal.config;

import com.demo.grportal.api.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bound API JSON bytes before parsing, including bodies without a declared length. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestSizeFilter extends OncePerRequestFilter {
    private final int maxBytes;
    private final ObjectMapper mapper;

    /** Bind a positive transport limit; retain at most the limit plus one detection byte. */
    public RequestSizeFilter(@Value("${request.max-bytes:65536}") int maxBytes, ObjectMapper mapper) {
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid request size limit.");
        this.maxBytes = maxBytes;
        this.mapper = mapper;
    }

    /** Pass non-JSON requests unchanged and reject oversized JSON with fixed correlated errors. */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String type = request.getContentType();
        String media = type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.startsWith("/api/") || !(media.equals("application/json") || media.endsWith("+json"))) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > maxBytes) {
            reject(request, response);
            return;
        }
        byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            reject(request, response);
            return;
        }
        chain.doFilter(new BufferedJsonRequest(request, body), response);
    }

    /** Return a safe envelope without reflecting payload or server configuration. */
    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), ApiError.of(request, "REQUEST_TOO_LARGE", "Request body is too large."));
    }

    /** Replay the bounded synchronous JSON body to the controller's message converter. */
    private static class BufferedJsonRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        /** Retain only bytes already checked against the transport limit. */
        BufferedJsonRequest(HttpServletRequest request, byte[] body) { super(request); this.body = body; }
        /** Supply the converter with a fresh synchronous stream. */
        @Override public ServletInputStream getInputStream() {
            var input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] bytes, int offset, int length) { return input.read(bytes, offset, length); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new IllegalStateException("Synchronous JSON request."); }
            };
        }
        /** Respect the submitted encoding when a synchronous consumer requests characters. */
        @Override public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding)));
        }
    }
}
