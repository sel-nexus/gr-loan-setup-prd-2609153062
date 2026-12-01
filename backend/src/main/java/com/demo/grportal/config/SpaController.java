package com.demo.grportal.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Forward client routes while leaving API, Actuator and file requests to their real handlers. */
@Controller
public class SpaController {
    /** Serve root and extensionless deep links without intercepting reserved namespaces or assets. */
    @GetMapping({"/","/{path:^(?!api$|actuator$)[^\\.]+}","/{path:^(?!api$|actuator$)[^\\.]+}/**"})
    public String spa(HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        if(path.equals("/api") || path.startsWith("/api/") || path.equals("/actuator")
                || path.startsWith("/actuator/") || path.contains("."))
            { response.setStatus(404);return null; }
        return "forward:/index.html";
    }
}
