package com.dreamspace.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

public final class RequestIdFilter extends OncePerRequestFilter {
  public static final String HEADER = "X-Request-Id";

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                  FilterChain chain) throws ServletException, IOException {
    String requestId = request.getHeader(HEADER);
    if (requestId == null || requestId.isBlank() || requestId.length() > 128) {
      requestId = UUID.randomUUID().toString();
    }
    request.setAttribute("requestId", requestId);
    response.setHeader(HEADER, requestId);
    String traceId = request.getHeader("X-Trace-Id");
    if (traceId == null || traceId.isBlank() || traceId.length() > 128) traceId = requestId;
    response.setHeader("X-Trace-Id", traceId);
    try (MDC.MDCCloseable ignored = MDC.putCloseable("request_id", requestId);
         MDC.MDCCloseable traceIgnored = MDC.putCloseable("trace_id", traceId)) {
      chain.doFilter(request, response);
    }
  }
}
