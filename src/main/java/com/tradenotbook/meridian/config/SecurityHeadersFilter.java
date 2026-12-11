package com.tradenotbook.meridian.config;

import com.tradenotbook.meridian.layers.Logs;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * LAYERS 8 + 12 — port of src/middleware.ts.
 *
 * Applies security headers to every response (defence in depth behind
 * the app's own validation) and stamps a request id so any response can
 * be correlated with the structured access logs.
 */
@Component
@Order(1)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    private static final Map<String, String> SECURITY_HEADERS = new LinkedHashMap<>();

    static {
        SECURITY_HEADERS.put("X-Content-Type-Options", "nosniff");
        SECURITY_HEADERS.put("X-Frame-Options", "DENY");
        SECURITY_HEADERS.put("Referrer-Policy", "strict-origin-when-cross-origin");
        SECURITY_HEADERS.put("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        SECURITY_HEADERS.put("X-DNS-Prefetch-Control", "on");
    }

    private final Logs logs;

    public SecurityHeadersFilter(Logs logs) {
        this.logs = logs;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        for (Map.Entry<String, String> e : SECURITY_HEADERS.entrySet()) {
            res.setHeader(e.getKey(), e.getValue());
        }
        String incoming = req.getHeader("x-request-id");
        res.setHeader("X-Request-Id", incoming != null && !incoming.isBlank() ? incoming : logs.newRequestId());
        chain.doFilter(req, res);
    }
}
