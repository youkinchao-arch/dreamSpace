package com.dreamspace.admin.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminAuthErrorHandlerTest {
  @Test void responseStatusExceptionsKeepTheirHttpStatusAndReason() {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getAttribute("requestId")).thenReturn("request-1");
    var response = new AdminAuthErrorHandler().status(request, new ResponseStatusException(HttpStatus.BAD_REQUEST, "bad range"));
    assertEquals(400, response.getStatusCode().value());
    assertEquals("bad range", response.getBody().message());
  }
  @Test void unexpectedErrorIsStableAndDoesNotExposeCause() {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getAttribute("requestId")).thenReturn("req-500");
    ResponseEntity<?> response = new AdminAuthErrorHandler().unexpected(request);
    assertEquals(500, response.getStatusCode().value());
    var body = (com.dreamspace.shared.api.ApiError) response.getBody();
    assertEquals("INTERNAL_ERROR", body.code());
    assertEquals("Service temporarily unavailable", body.message());
    assertEquals("req-500", body.requestId());
    assertFalse(body.message().contains("Exception"));
  }
}
