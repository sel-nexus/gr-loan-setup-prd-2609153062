package com.demo.grportal.api;

import com.demo.grportal.config.CorrelationFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Serve a public process liveness probe independent of session and synthetic data. */
@RestController
public class HealthController {
    /** Return readiness without exposing implementation diagnostics. */
    @GetMapping("/api/health") public Map<String,String> health(HttpServletRequest request) {
        return Map.of("status","UP","correlationId",String.valueOf(request.getAttribute(CorrelationFilter.ATTRIBUTE)));
    }
}
