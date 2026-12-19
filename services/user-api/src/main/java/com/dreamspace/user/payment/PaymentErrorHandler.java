package com.dreamspace.user.payment;

import com.dreamspace.shared.api.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes=PaymentController.class)
public class PaymentErrorHandler {
  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ApiError> status(ResponseStatusException failure,HttpServletRequest request){int status=failure.getStatusCode().value();String code=switch(status){case 401->"UNAUTHORIZED";case 404->"NOT_FOUND";case 409->"CONFLICT";case 503->"UPSTREAM_UNAVAILABLE";default->"INVALID_REQUEST";};return ResponseEntity.status(status).body(new ApiError(code,failure.getReason(),String.valueOf(request.getAttribute("requestId")==null?"":request.getAttribute("requestId")),com.dreamspace.user.localization.UserMessageKeys.key(failure.getReason(),"errors.paymentUnavailable"),java.util.Map.of()));}
  @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,org.springframework.http.converter.HttpMessageNotReadableException.class})
  ResponseEntity<ApiError> invalid(){return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST","支付请求参数无效","","errors.invalidPaymentParameters",java.util.Map.of()));}
}
