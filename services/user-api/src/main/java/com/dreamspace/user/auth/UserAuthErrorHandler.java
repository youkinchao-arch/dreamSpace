package com.dreamspace.user.auth;

import com.dreamspace.shared.api.ApiError;
import com.dreamspace.shared.api.ErrorCode;
import com.dreamspace.user.generation.GenerationTaskService;
import com.dreamspace.user.generation.GenerationTagService;
import com.dreamspace.user.generation.GenerationOptionsService;
import com.dreamspace.user.generation.GenerationReferenceImageService;
import com.dreamspace.user.generation.ImageQuoteService;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.user.entitlement.RedemptionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class UserAuthErrorHandler {
  @ExceptionHandler(UserAuthService.UnauthorizedException.class)
  ResponseEntity<ApiError> unauthorized(HttpServletRequest request) {
    return ResponseEntity.status(401).body(new ApiError("UNAUTHORIZED","账号或密码错误",request.getAttribute("requestId")==null?"":request.getAttribute("requestId").toString(),request.getRequestURI().endsWith("/login")?"errors.invalidCredentials":"errors.sessionExpired",java.util.Map.of()));
  }

  @ExceptionHandler(RegistrationConsent.VersionMismatch.class)
  ResponseEntity<ApiError> agreementChanged(HttpServletRequest request) {
    return response(400, ErrorCode.INVALID_REQUEST, "协议版本已更新，请刷新页面并重新阅读", request);
  }

  @ExceptionHandler(UserAuthService.AgreementRequiredException.class)
  ResponseEntity<ApiError> agreementRequired(HttpServletRequest request) {
    return response(400, ErrorCode.INVALID_REQUEST, "请先阅读并同意相关协议", request);
  }

  @ExceptionHandler(UserAuthService.EmailAlreadyExistsException.class)
  ResponseEntity<ApiError> emailExists(HttpServletRequest request) { return response(409, ErrorCode.CONFLICT, "邮箱已存在", request); }

  @ExceptionHandler(UserAuthService.InvalidProfileException.class)
  ResponseEntity<ApiError> invalidProfile(HttpServletRequest request) { return response(400, ErrorCode.INVALID_REQUEST, "邮箱或密码格式无效", request); }

  @ExceptionHandler(UserAuthService.InvalidIdentityException.class)
  ResponseEntity<ApiError> invalidIdentity(HttpServletRequest request) { return response(400, ErrorCode.INVALID_REQUEST, "昵称须为 2–24 个字符，个人简介最多 120 个字符，且不能包含控制字符", request); }

  @ExceptionHandler(UserAuthService.CurrentPasswordInvalidException.class)
  ResponseEntity<ApiError> currentPasswordInvalid(HttpServletRequest request) { return response(400, ErrorCode.INVALID_REQUEST, "当前密码不正确", request); }

  @ExceptionHandler(UserAuthService.VerificationCodeInvalidException.class)
  ResponseEntity<ApiError> verificationInvalid(HttpServletRequest request) { return response(400, ErrorCode.INVALID_REQUEST, "验证码无效或已过期", request); }

  @ExceptionHandler(UserAuthService.SliderUnavailableException.class)
  ResponseEntity<ApiError> sliderUnavailable(HttpServletRequest request) {
    return response(503, ErrorCode.UPSTREAM_UNAVAILABLE, "滑动验证暂不可用，请稍后重试", request);
  }

  @ExceptionHandler(UserAuthService.SliderInvalidException.class)
  ResponseEntity<ApiError> sliderInvalid(HttpServletRequest request) { return response(400, ErrorCode.INVALID_REQUEST, "滑动验证无效或已过期，请重新验证", request); }

  @ExceptionHandler(UserAuthService.SliderRateLimitException.class)
  ResponseEntity<ApiError> sliderRateLimited(HttpServletRequest request, UserAuthService.SliderRateLimitException error) {
    return ResponseEntity.status(429).header("Retry-After", Long.toString(error.retryAfterSeconds()))
        .body(errorResponse(ErrorCode.RATE_LIMITED, "验证请求过于频繁，请稍后重试", request));
  }

  @ExceptionHandler(UserAuthService.VerificationRateLimitException.class)
  ResponseEntity<ApiError> verificationRateLimited(HttpServletRequest request, UserAuthService.VerificationRateLimitException error) {
    return ResponseEntity.status(429).header("Retry-After", Long.toString(error.retryAfterSeconds()))
        .body(errorResponse(ErrorCode.RATE_LIMITED, "验证码请求过于频繁，请稍后重试", request));
  }

  @ExceptionHandler(UserAuthService.MailUnavailableException.class)
  ResponseEntity<ApiError> mailUnavailable(HttpServletRequest request) { return response(503, ErrorCode.UPSTREAM_UNAVAILABLE, "邮件服务暂不可用，请稍后重试", request); }

  @ExceptionHandler(GenerationTaskService.InvalidTaskException.class)
  ResponseEntity<ApiError> invalidTask(HttpServletRequest request, GenerationTaskService.InvalidTaskException error) {
    return response(400, ErrorCode.INVALID_REQUEST, error.getMessage(), request);
  }

  @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
      org.springframework.web.bind.MissingRequestHeaderException.class,
      org.springframework.web.bind.MissingServletRequestParameterException.class})
  ResponseEntity<ApiError> malformedInput(HttpServletRequest request) {
    return response(400, ErrorCode.INVALID_REQUEST, "请求参数无效", request);
  }

  @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
  ResponseEntity<ApiError> unsupportedMediaType(HttpServletRequest request) {
    return response(415, ErrorCode.INVALID_REQUEST, "请求内容类型不支持", request);
  }

  @ExceptionHandler(GenerationTagService.InvalidTagSelectionException.class)
  ResponseEntity<ApiError> invalidTagSelection(HttpServletRequest request, GenerationTagService.InvalidTagSelectionException error) {
    return response(400, ErrorCode.INVALID_REQUEST, error.getMessage(), request);
  }

  @ExceptionHandler(GenerationTaskService.PromptTooLongException.class)
  ResponseEntity<ApiError> promptTooLong(HttpServletRequest request, GenerationTaskService.PromptTooLongException error) {
    Object requestId = request.getAttribute("requestId");
    return ResponseEntity.badRequest().body(new ApiError("PROMPT_TOO_LONG", error.getMessage(),
        requestId == null ? "" : requestId.toString(), "errors.promptTooLong",
        java.util.Map.of("p0", error.limit())));
  }

  @ExceptionHandler(GenerationTaskService.InsufficientCreditsException.class)
  ResponseEntity<ApiError> insufficientCredits(HttpServletRequest request) {
    return response(409, ErrorCode.CONFLICT, "可用点数不足", request);
  }

  @ExceptionHandler(GenerationTaskService.PricingChangedException.class)
  ResponseEntity<ApiError> pricingChanged(HttpServletRequest request) {
    return ResponseEntity.status(409).body(new ApiError("PRICING_CHANGED", "资费已更新，请确认新的预计点数后重新提交", request.getAttribute("requestId")==null?"":request.getAttribute("requestId").toString(),"errors.pricingChanged",java.util.Map.of()));
  }

  @ExceptionHandler(com.dreamspace.user.generation.ImageQuoteService.SelectionChangedException.class)
  ResponseEntity<ApiError> selectionChanged(HttpServletRequest request,com.dreamspace.user.generation.ImageQuoteService.SelectionChangedException error) {
    Object id=request.getAttribute("requestId");
    return ResponseEntity.status(409).body(new ApiError(error.code(),error.getMessage(),id==null?"":id.toString(),"errors."+switch(error.code()) {
      case "MODEL_UNAVAILABLE" -> "imageModelUnavailable";
      case "MODEL_CHANGED" -> "imageModelChanged";
      case "QUOTE_USED" -> "quoteUsed";
      case "QUOTE_MISMATCH" -> "quoteMismatch";
      default -> "quoteExpired";
    },java.util.Map.of()));
  }

  @ExceptionHandler(com.dreamspace.user.generation.ImageQuoteService.QuoteUnavailableException.class)
  ResponseEntity<ApiError> quoteUnavailable(HttpServletRequest request) {
    return response(503, ErrorCode.UPSTREAM_UNAVAILABLE,"报价服务暂不可用，请稍后重试",request);
  }

  @ExceptionHandler(GenerationOptionsService.ModelUnavailableException.class)
  ResponseEntity<ApiError> modelUnavailable(HttpServletRequest request) {
    return response(503, ErrorCode.UPSTREAM_UNAVAILABLE, "图片生成服务暂不可用，请稍后重试", request);
  }

  @ExceptionHandler(GenerationOptionsService.ReferenceImageUnavailableException.class)
  ResponseEntity<ApiError> referenceUnavailable(HttpServletRequest request) {
    return ResponseEntity.status(409).body(new ApiError("REFERENCE_IMAGE_UNAVAILABLE", "当前生成节点暂不支持参考图，请移除参考图后重试", request.getAttribute("requestId")==null?"":request.getAttribute("requestId").toString(),"errors.referenceUnavailable",java.util.Map.of()));
  }

  @ExceptionHandler(GenerationTaskService.ReferenceImageOwnershipException.class)
  ResponseEntity<ApiError> referenceOwnership(HttpServletRequest request) {
    return response(404, ErrorCode.NOT_FOUND, "参考图不存在、已过期或无权访问", request);
  }

  @ExceptionHandler(ImageQuoteService.ReferenceSelectionException.class)
  ResponseEntity<ApiError> referenceSelection(HttpServletRequest request,ImageQuoteService.ReferenceSelectionException error) {
    Object id=request.getAttribute("requestId");
    return ResponseEntity.status(error.missing()?404:400).body(new ApiError(
        error.missing()?"REFERENCE_NOT_FOUND":"REFERENCE_INCOMPATIBLE",error.getMessage(),id==null?"":id.toString(),
        error.missing()?"errors.modelReferenceExpired":"errors.modelReferenceLimits",java.util.Map.of()));
  }

  @ExceptionHandler(GenerationTaskService.IdempotencyConflictException.class)
  ResponseEntity<ApiError> idempotencyConflict(HttpServletRequest request) {
    return response(409, ErrorCode.CONFLICT, "重复请求标识已用于不同的生成参数，请刷新后重试", request);
  }

  @ExceptionHandler(GenerationTaskService.TagIdempotencyConflictException.class)
  ResponseEntity<ApiError> tagIdempotencyConflict(HttpServletRequest request) {
    return response(409, ErrorCode.CONFLICT, "重复请求标识已用于不同的标签选择，请刷新后重试", request);
  }

  @ExceptionHandler(GenerationReferenceImageService.ReferenceImageNotFoundException.class)
  ResponseEntity<ApiError> referenceNotFound(HttpServletRequest request) {
    return response(404, ErrorCode.NOT_FOUND, "参考图不存在、已过期或无权访问", request);
  }

  @ExceptionHandler(GenerationReferenceImageService.ReferenceImageInUseException.class)
  ResponseEntity<ApiError> referenceInUse(HttpServletRequest request) {
    return response(409, ErrorCode.CONFLICT, "该参考图已被创作记录使用，不能删除", request);
  }

  @ExceptionHandler(ImagePayloadValidator.InvalidImageException.class)
  ResponseEntity<ApiError> invalidImage(HttpServletRequest request, ImagePayloadValidator.InvalidImageException error) {
    return response(400, ErrorCode.INVALID_REQUEST, error.getMessage(), request);
  }

  @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
  ResponseEntity<ApiError> uploadTooLarge(HttpServletRequest request) {
    return response(400, ErrorCode.INVALID_REQUEST, "参考图文件大小超过 49 MB", request);
  }

  @ExceptionHandler(GenerationTaskService.RateLimitExceededException.class)
  ResponseEntity<ApiError> rateLimited(HttpServletRequest request, GenerationTaskService.RateLimitExceededException error) {
    long retryAfterSeconds = Math.max(1, error.retryAfterSeconds());
    return ResponseEntity.status(429)
        .header("Retry-After", Long.toString(retryAfterSeconds))
        .body(errorResponse(ErrorCode.RATE_LIMITED, "请求过于频繁，请稍后重试", request));
  }

  @ExceptionHandler(GenerationTaskService.TaskNotFoundException.class)
  ResponseEntity<ApiError> taskNotFound(HttpServletRequest request) {
    return response(404, ErrorCode.NOT_FOUND, "生成任务不存在", request);
  }

  @ExceptionHandler(RedemptionService.InvalidRedemptionException.class)
  ResponseEntity<ApiError> invalidRedemption(HttpServletRequest request) {
    return response(400, ErrorCode.INVALID_REQUEST, "兑换码无效或已使用", request);
  }

  @ExceptionHandler({GenerationTaskService.AccountUnavailableException.class,
      GenerationTaskService.CreditLedgerInconsistentException.class,
      UserAuthService.CreditsUnavailableException.class})
  ResponseEntity<ApiError> accountUnavailable(HttpServletRequest request) {
    return response(409, ErrorCode.CONFLICT, "额度账户暂不可用", request);
  }

  @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
  ResponseEntity<ApiError> businessStatus(org.springframework.web.server.ResponseStatusException failure,HttpServletRequest request){int status=failure.getStatusCode().value();String code=status==404?"NOT_FOUND":status==401?"UNAUTHORIZED":status==409?"CONFLICT":"INVALID_REQUEST";return ResponseEntity.status(status).body(new ApiError(code,failure.getReason(),String.valueOf(request.getAttribute("requestId")==null?"":request.getAttribute("requestId")),com.dreamspace.user.localization.UserMessageKeys.key(failure.getReason(),"errors.operationFailed"),java.util.Map.of()));}
  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiError> unexpected(HttpServletRequest request) {
    return response(500, ErrorCode.INTERNAL_ERROR, "服务暂时不可用，请稍后重试", request);
  }

  private ResponseEntity<ApiError> response(
      int status, ErrorCode code, String message, HttpServletRequest request) {
    return ResponseEntity.status(status).body(errorResponse(code, message, request));
  }

  private ApiError errorResponse(ErrorCode code, String message, HttpServletRequest request) {
    Object requestId = request.getAttribute("requestId");
    return new ApiError(code.name(),message,requestId==null?"":requestId.toString(),com.dreamspace.user.localization.UserMessageKeys.key(message,"errors.operationFailed"),java.util.Map.of());
  }
}
