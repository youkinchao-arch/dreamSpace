package com.dreamspace.admin.settings;

import com.dreamspace.shared.api.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/** Never return binding, SQL or SMTP exception text: they can contain credentials. */
@RestControllerAdvice(assignableTypes = {SystemSettingsAdminController.class, PricingSettingsAdminController.class, TagAnalysisSettingsAdminController.class})
public class SystemSettingsErrorHandler {
  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<ApiError> business(ResponseStatusException error, HttpServletRequest request) {
    return response(error.getStatusCode().value(), error.getReason(), request);
  }
  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
  public ResponseEntity<ApiError> invalid(Exception ignored, HttpServletRequest request) {
    return response(400, "配置格式无效，请检查输入内容", request);
  }
  @ExceptionHandler(Exception.class)
  public ResponseEntity<ApiError> unavailable(Exception ignored, HttpServletRequest request) {
    return response(503, "系统配置服务暂不可用，请稍后重试", request);
  }
  private ResponseEntity<ApiError> response(int status, String message, HttpServletRequest request) {
    Object id = request.getAttribute("requestId");
    return ResponseEntity.status(status).body(new ApiError("SYSTEM_SETTINGS_ERROR", message == null ? "系统配置请求失败" : message, id == null ? "" : id.toString()));
  }
}
