package com.dreamspace.admin.models;

import com.dreamspace.admin.dashboard.DashboardAdminController;
import com.dreamspace.admin.entitlement.RefundAdminController;
import com.dreamspace.admin.generation.GenerationReviewController;
import com.dreamspace.admin.operations.OperationsAdminController;
import com.dreamspace.admin.users.UserAdminController;
import com.dreamspace.shared.api.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = {ModelAdminController.class, AiTagModelAdminController.class, GenerationReviewController.class,
    UserAdminController.class, DashboardAdminController.class, RefundAdminController.class,
    OperationsAdminController.class})
public class ModelAdminErrorHandler {
  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
  ResponseEntity<ApiError> malformed(HttpServletRequest request, Exception ignored) {
    // Binding failures may contain the supplied JSON (including API Keys); never echo them.
    return response(400, "MODEL_CONFIGURATION_ERROR", "配置请求格式无效，请检查字段类型及标识", request);
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ApiError> invalid(HttpServletRequest request, ResponseStatusException failure) {
    return ResponseEntity.status(failure.getStatusCode()).body(new ApiError("MODEL_CONFIGURATION_ERROR",
        failure.getReason() == null ? "模型配置请求失败" : failure.getReason(), requestId(request)));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ApiError> unavailable(HttpServletRequest request, DataAccessException ignored) {
    // SQL and driver errors can contain connection details or encrypted credential values.
    return response(503, "MODEL_CONFIGURATION_UNAVAILABLE", "配置服务暂不可用，请稍后重试", request);
  }

  private ResponseEntity<ApiError> response(int status, String code, String message, HttpServletRequest request) {
    return ResponseEntity.status(status).body(new ApiError(code, message, requestId(request)));
  }

  private String requestId(HttpServletRequest request) {
    Object value = request.getAttribute("requestId");
    return value == null ? "" : value.toString();
  }
}
