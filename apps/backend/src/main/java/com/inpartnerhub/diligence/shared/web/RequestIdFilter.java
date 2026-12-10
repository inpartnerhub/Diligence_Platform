package com.inpartnerhub.diligence.shared.web;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Gives every request a correlation id (BE-05). A client (or the ingress) may supply {@code X-Request-Id}; otherwise
 * one is generated. The id and, when present, the W3C {@code traceparent} trace id are put in the MDC so every log
 * line of the request carries them — the structured ECS console format ({@code logging.structured.format.console})
 * emits MDC entries as JSON fields — and the id is echoed in the {@code X-Request-Id} response header so a caller can
 * quote it when reporting a problem. Runs first so even filters that reject a request (body limit, auth) log with it.
 * Transaction/span correlation to the database stays in {@link RowLevelSecurityTransactionManager}; this is only the
 * HTTP edge.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    static final String REQUEST_ID_HEADER = "X-Request-Id";
    static final String TRACEPARENT_HEADER = "traceparent";
    static final String REQUEST_ID_MDC_KEY = "request.id";
    static final String TRACE_ID_MDC_KEY = "trace.id";

    /** A supplied id is trusted only when it is short and printable, so it can never forge a log line or header. */
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[\\x21-\\x7e]{1,128}");
    /** {@code version "-" trace-id "-" parent-id "-" trace-flags}; we keep the 32-hex trace id. */
    private static final Pattern TRACEPARENT = Pattern.compile("[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var requestId = requestId(request.getHeader(REQUEST_ID_HEADER));
        var traceId = traceId(request.getHeader(TRACEPARENT_HEADER));

        MDC.put(REQUEST_ID_MDC_KEY, requestId);
        if (traceId != null) {
            MDC.put(TRACE_ID_MDC_KEY, traceId);
        }
        response.setHeader(REQUEST_ID_HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(REQUEST_ID_MDC_KEY);
            MDC.remove(TRACE_ID_MDC_KEY);
        }
    }

    private static String requestId(String supplied) {
        if (supplied != null && SAFE_REQUEST_ID.matcher(supplied).matches()) {
            return supplied;
        }
        return UUID.randomUUID().toString();
    }

    private static String traceId(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        var matcher = TRACEPARENT.matcher(traceparent);
        return matcher.matches() ? matcher.group(1) : null;
    }
}
