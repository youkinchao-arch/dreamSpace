package com.dreamspace.user.auth;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/auth/wechat")
public class WechatLoginController {
  static final String COOKIE = "__Host-ds-wechat";
  private final WechatLoginConfig config;
  private final WechatFlows flows;
  private final WechatAccounts accounts;
  private final SliderChallengeService slider;

  WechatLoginController(WechatLoginConfig config, WechatFlows flows, WechatAccounts accounts,
                        SliderChallengeService slider) {
    this.config = config;
    this.flows = flows;
    this.accounts = accounts;
    this.slider = slider;
  }

  public record StartRequest(String channel, String language) {}
  public record Redirect(String attempt, String authorizationUrl) {}
  public record Attempt(String attempt) {}

  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<com.dreamspace.shared.api.ApiError> malformedBody(HttpServletRequest request) {
    Object id = request.getAttribute("requestId");
    return ResponseEntity.badRequest().header(HttpHeaders.CACHE_CONTROL,"no-store").body(
        new com.dreamspace.shared.api.ApiError("INVALID_REQUEST","请求参数无效",id == null ? "" : id.toString(),
            "errors.invalidRequest",java.util.Map.of()));
  }

  @GetMapping("/options")
  public ResponseEntity<WechatLoginConfig.Options> options() {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(config.options());
  }

  @PostMapping(value="/start", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Redirect> start(@RequestBody StartRequest body, HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    WechatFlows.Start started = flows.start(body.channel(),"en".equals(body.language()),http.getRemoteAddr(),browser);
    var cookie = ResponseCookie.from(COOKIE,started.browser()).httpOnly(true).secure(true)
        .sameSite("Lax").path("/").maxAge(WechatFlows.AUTHORIZE.plus(WechatFlows.FINISH)).build();
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store")
        .header(HttpHeaders.SET_COOKIE,cookie.toString())
        .body(new Redirect(started.attempt(),started.url()));
  }

  @GetMapping("/callback")
  public ResponseEntity<Void> callback(HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    String outcome;
    try {
      String[] state = http.getParameterValues("state");
      String[] codes = http.getParameterValues("code");
      if (state == null || state.length != 1) throw WechatLoginConfig.expired();
      String code = codes != null && codes.length == 1 && http.getParameter("error") == null ? codes[0] : null;
      flows.callback(state[0],browser,code);
      outcome = "complete";
    } catch (WechatFlows.Declined declined) {
      outcome = "cancelled";
    } catch (ResponseStatusException rejected) {
      outcome = rejected.getStatusCode().value() == 410 ? "expired" : "failed";
    } catch (RuntimeException unavailable) {
      outcome = "failed";
    }
    // Never forward OAuth parameters or a login token to the SPA, referrer or a caller-supplied return URL.
    return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/#wechat/"+outcome))
        .header(HttpHeaders.CACHE_CONTROL,"no-store").header("Referrer-Policy","no-referrer").build();
  }

  @PostMapping(value="/complete", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<WechatAccounts.Completion> complete(@RequestBody Attempt body, HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store")
        .body(accounts.complete(body.attempt(),browser));
  }

  @PostMapping(value="/register", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<UserAuthService.RegistrationResult> register(
      @RequestBody JsonNode body, HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    // Validate JSON types before claiming the pending login. Jackson's default scalar
    // conversions must never count a string or number as explicit agreement.
    JsonNode consent = body.path("agreementAccepted");
    if (!consent.isBoolean() || !consent.booleanValue())
      throw new UserAuthService.AgreementRequiredException();
    validateForm(body,"attempt","agreementAccepted","invitationCode");
    JsonNode invitation = body.path("invitationCode");
    if (!invitation.isMissingNode() && !invitation.isNull() && !invitation.isTextual())
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"邀请码无效，请修改或清空后继续");
    var input = new WechatAccounts.Registration(body.get("attempt").textValue(),true,invitation.textValue());
    var session = accounts.register(input,browser);
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(session);
  }

  @PostMapping(value="/binding-codes", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Void> retiredBindingCode(@RequestBody JsonNode ignored, HttpServletRequest http) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    throw WechatLoginConfig.expired();
  }

  @PostMapping(value="/bind", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<UserAuthService.RegistrationResult> bind(@RequestBody JsonNode body, HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    if (!body.path("confirmed").isBoolean() || !body.get("confirmed").booleanValue())
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请求参数无效");
    validateForm(body,"attempt","email","password","confirmed","sliderChallengeId","sliderX");
    if (!body.path("email").isTextual() || !body.path("password").isTextual())
      throw new UserAuthService.InvalidProfileException();
    if (!body.path("sliderChallengeId").isTextual() || !body.path("sliderX").isInt())
      throw new UserAuthService.SliderInvalidException();
    String email = body.get("email").textValue();
    slider.verify("wechat_binding",email,body.get("sliderChallengeId").textValue(),body.get("sliderX").intValue());
    var session = accounts.bind(body.get("attempt").textValue(),browser,email,body.get("password").textValue());
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(session);
  }

  // Reject cached V54 forms instead of silently discarding credentials and creating another account.
  private static void validateForm(JsonNode body, String... allowed) {
    if (!body.path("attempt").isTextual())
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请求参数无效");
    var names = java.util.Set.of(allowed);
    var fields = body.fieldNames();
    while (fields.hasNext()) {
      if (!names.contains(fields.next())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请求参数无效");
    }
  }

  @PostMapping(value="/cancel", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Void> cancel(@RequestBody Attempt body, HttpServletRequest http,
      @CookieValue(name=COOKIE,required=false) String browser) {
    config.requireOrigin(http.getHeader(HttpHeaders.ORIGIN));
    flows.cancel(body.attempt(),browser);
    return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }
}
