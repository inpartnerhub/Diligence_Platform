package com.inpartnerhub.diligence.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** BE-05: every request carries a correlation id in the MDC (so it reaches the ECS logs) and in the response header. */
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void generatesAnIdWhenNoneIsSuppliedAndEchoesIt() throws Exception {
        var response = new MockHttpServletResponse();
        var seen = runCapturingMdc(new MockHttpServletRequest("GET", "/api/v1/me"), response);

        var id = response.getHeader("X-Request-Id");
        assertThat(id).isNotBlank();
        assertThat(seen).containsEntry("request.id", id);
        assertThat(MDC.get("request.id")).isNull(); // cleared after the request
    }

    @Test
    void keepsASafeSuppliedId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/me");
        request.addHeader("X-Request-Id", "edge-abc-123");
        var response = new MockHttpServletResponse();

        var seen = runCapturingMdc(request, response);

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("edge-abc-123");
        assertThat(seen).containsEntry("request.id", "edge-abc-123");
    }

    @Test
    void replacesAnUnsafeSuppliedId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/me");
        request.addHeader("X-Request-Id", "bad\r\nInjected: header");
        var response = new MockHttpServletResponse();

        runCapturingMdc(request, response);

        assertThat(response.getHeader("X-Request-Id")).doesNotContain("\n", "\r");
        assertThat(response.getHeader("X-Request-Id")).isNotEqualTo("bad\r\nInjected: header");
    }

    @Test
    void extractsTheTraceIdFromAValidTraceparent() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/me");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        var response = new MockHttpServletResponse();

        var seen = runCapturingMdc(request, response);

        assertThat(seen).containsEntry("trace.id", "4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    void ignoresAMalformedTraceparent() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/me");
        request.addHeader("traceparent", "not-a-traceparent");
        var response = new MockHttpServletResponse();

        var seen = runCapturingMdc(request, response);

        assertThat(seen).doesNotContainKey("trace.id");
    }

    /** Runs the filter and returns the MDC as it was seen inside the chain (the filter clears it afterwards). */
    private Map<String, String> runCapturingMdc(MockHttpServletRequest request, MockHttpServletResponse response)
            throws Exception {
        var captured = new HashMap<String, String>();
        filter.doFilter(request, response, (req, res) -> {
            var context = MDC.getCopyOfContextMap();
            if (context != null) {
                captured.putAll(context);
            }
        });
        return captured;
    }
}
