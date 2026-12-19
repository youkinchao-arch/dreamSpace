package com.dreamspace.admin.auth;

import com.dreamspace.shared.api.ApiError;
import com.dreamspace.shared.api.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class AdminAuthErrorHandler {
  @ExceptionHandler(AdminAuthService.NoPermissionException.class)
  ResponseEntity<ApiError> forbidden(HttpServletRequest request) {
    Object requestId = request.getAttribute("requestId");
    String id = requestId == null ? "" : requestId.toString();
    return ResponseEntity.status(403).body(new ApiError(ErrorCode.FORBIDDEN.name(), "No administrative permission", id));
  }

  @ExceptionHandler(AdminAuthService.DependencyUnavailableException.class)
  ResponseEntity<ApiError> unavailable(HttpServletRequest request) {
    Object requestId = request.getAttribute("requestId");
    String id = requestId == null ? "" : requestId.toString();
    return ResponseEntity.status(503).body(new ApiError(ErrorCode.INTERNAL_ERROR.name(), "Service temporarily unavailable", id));
  }

  @ExceptionHandler(AdminAuthService.UnauthorizedException.class)
  ResponseEntity<ApiError> unauthorized(HttpServletRequest request) {
    Object requestId = request.getAttribute("requestId");
    String id = requestId == null ? "" : requestId.toString();
    return ResponseEntity.status(401).body(new ApiError(ErrorCode.UNAUTHORIZED.name(), "Invalid credentials", id));
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ApiError> status(HttpServletRequest request, ResponseStatusException failure) {
    Object requestId = request.getAttribute("requestId");
    String id = requestId == null ? "" : requestId.toString();
    return ResponseEntity.status(failure.getStatusCode()).body(new ApiError(
        failure.getStatusCode().value() == 400 ? "BAD_REQUEST" : "REQUEST_FAILED",
        failure.getReason() == null ? "Request failed" : failure.getReason(), id));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiError> unexpected(HttpServletRequest request) {
    Object requestId = request.getAttribute("requestId");
    String id = requestId == null ? "" : requestId.toString();
    return ResponseEntity.status(500).body(new ApiError(ErrorCode.INTERNAL_ERROR.name(),
        "Service temporarily unavailable", id));
  }
}
