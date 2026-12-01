package com.keyloop.operate.docviewer.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Headers for an HTTP API that also serves Swagger UI.
 * HSTS and CSP are left to the TLS edge: this process listens on HTTP,
 * and a strict CSP would block the Swagger scripts.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ApiSecurityHeadersFilter extends OncePerRequestFilter {

    static final String CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    static final String CACHE_CONTROL = "Cache-Control";
    static final String FRAME_OPTIONS = "X-Frame-Options";
    static final String REFERRER_POLICY = "Referrer-Policy";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } finally {
            apply(response);
        }
    }

    static void apply(HttpServletResponse response) {
        response.setHeader(CONTENT_TYPE_OPTIONS, "nosniff");
        response.setHeader(CACHE_CONTROL, "no-store");
        response.setHeader(FRAME_OPTIONS, "DENY");
        response.setHeader(REFERRER_POLICY, "no-referrer");
    }
}
