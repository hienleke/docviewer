package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.RequestIds;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Assigns one request id for the servlet thread. A caller may send {@value #HEADER}
 * when it is a short token without control characters. Anything else is replaced.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Request-ID";
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolve(request.getHeader(HEADER));
        String previous = MDC.get(RequestIds.MDC_KEY);
        response.setHeader(HEADER, requestId);
        MDC.put(RequestIds.MDC_KEY, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(RequestIds.MDC_KEY);
            } else {
                MDC.put(RequestIds.MDC_KEY, previous);
            }
        }
    }

    static String resolve(String header) {
        if (header == null || containsControl(header) || !TOKEN.matcher(header.trim()).matches()) {
            return UUID.randomUUID().toString();
        }
        return header.trim();
    }

    private static boolean containsControl(String header) {
        for (int index = 0; index < header.length(); index++) {
            char character = header.charAt(index);
            if (character <= 0x1F || character == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
