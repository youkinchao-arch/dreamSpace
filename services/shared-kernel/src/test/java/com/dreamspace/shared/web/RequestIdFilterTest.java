package com.dreamspace.shared.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {
  @Test
  void propagatesRequestAndTraceIdsIntoResponseAndMdc() throws Exception {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "request-123");
    request.addHeader("X-Trace-Id", "trace-456");
    var response = new MockHttpServletResponse();
    var seen = new AtomicReference<String>();
    new RequestIdFilter().doFilter(request, response, (req, res) ->
        seen.set(MDC.get("request_id") + "/" + MDC.get("trace_id")));
    assertEquals("request-123", response.getHeader("X-Request-Id"));
    assertEquals("trace-456", response.getHeader("X-Trace-Id"));
    assertEquals("request-123/trace-456", seen.get());
  }
}
