package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.dreamspace.shared.api.ErrorCode;
import com.dreamspace.user.generation.GenerationTaskService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.ResponseEntity;

class UserAuthErrorHandlerTest {
  @Test
  void rateLimitReturns429RetryAfterAndStablePublicError() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("requestId", "req-123");

    ResponseEntity<?> response = new UserAuthErrorHandler().rateLimited(
        request, new GenerationTaskService.RateLimitExceededException(17));

    assertEquals(429, response.getStatusCode().value());
    assertEquals("17", response.getHeaders().getFirst("Retry-After"));
    var error = (com.dreamspace.shared.api.ApiError) response.getBody();
    assertEquals(ErrorCode.RATE_LIMITED.name(), error.code());
    assertEquals("请求过于频繁，请稍后重试", error.message());
    assertEquals("req-123", error.requestId());
    assertEquals("errors.rateLimited", error.messageKey());
    assertEquals(java.util.Map.of(), error.params());
  }

  @Test
  void promptTooLongReturnsStablePublicError() {
    var request = new MockHttpServletRequest();
    request.setAttribute("requestId", "req-long");

    var response = new UserAuthErrorHandler().promptTooLong(
        request, new GenerationTaskService.PromptTooLongException());
    assertEquals(400, response.getStatusCode().value());
    var body = (com.dreamspace.shared.api.ApiError) response.getBody();
    assertEquals("PROMPT_TOO_LONG", body.code());
    assertEquals("errors.promptTooLong", body.messageKey());
    assertEquals(java.util.Map.of("p0", GenerationTaskService.MAX_PROMPT_LENGTH), body.params());
    assertEquals("req-long", body.requestId());
  }

  @Test void loginAndExpiredSessionUseDistinctKeysWithCompatibleFields() {
    var request = new MockHttpServletRequest(); request.setRequestURI("/api/user/auth/login");
    var login = new UserAuthErrorHandler().unauthorized(request).getBody();
    assertEquals("UNAUTHORIZED", login.code()); assertEquals("errors.invalidCredentials", login.messageKey());
    request.setRequestURI("/api/user/auth/profile");
    assertEquals("errors.sessionExpired", new UserAuthErrorHandler().unauthorized(request).getBody().messageKey());
    var legacy = new com.dreamspace.shared.api.ApiError("CODE", "legacy", "id");
    assertEquals("legacy", legacy.message()); assertEquals(java.util.Map.of(), legacy.params());
  }

  @Test void unexpectedErrorIsStableAndDoesNotExposeCause() {
    var request = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
    org.mockito.Mockito.when(request.getAttribute("requestId")).thenReturn("req-500");
    ResponseEntity<?> response = new UserAuthErrorHandler().unexpected(request);
    assertEquals(500, response.getStatusCode().value());
    var body = (com.dreamspace.shared.api.ApiError) response.getBody();
    assertEquals("INTERNAL_ERROR", body.code());
    assertEquals("服务暂时不可用，请稍后重试", body.message());
    assertEquals("req-500", body.requestId());
    assertEquals("errors.serviceUnavailable", body.messageKey());
    assertFalse(body.message().contains("Exception"));
  }
}
