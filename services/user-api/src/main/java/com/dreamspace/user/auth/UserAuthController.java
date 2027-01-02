package com.dreamspace.user.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.UUID;
import javax.imageio.ImageIO;
import com.dreamspace.shared.storage.ObjectStorage;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/auth")
public class UserAuthController {
  private final UserAuthService auth;
  private final EmailVerificationService verification;
  private final ObjectStorage storage;
  private final SliderChallengeService slider;

  public UserAuthController(UserAuthService auth, EmailVerificationService verification, ObjectStorage storage, SliderChallengeService slider) {
    this.auth = auth; this.verification = verification; this.storage = storage; this.slider = slider;
  }

  @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<com.dreamspace.shared.api.ApiError> malformedBody(HttpServletRequest request) {
    var id = request.getAttribute("requestId");
    return ResponseEntity.badRequest().body(new com.dreamspace.shared.api.ApiError(
        "INVALID_REQUEST", "请求参数无效", id == null ? "" : id.toString(), "errors.invalidRequest", java.util.Map.of()));
  }

  @PostMapping("/login")
  public UserAuthService.LoginResult login(@RequestBody LoginRequest request) {
    slider.verify("login", request.username(), request.sliderChallengeId(), request.sliderX());
    return auth.login(request.username(), request.password());
  }

  @PostMapping("/slider-challenges")
  public ResponseEntity<SliderChallengeService.Challenge> sliderChallenge(@RequestBody SliderChallengeRequest request, HttpServletRequest http) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(slider.create(request.purpose(), request.binding(), http.getRemoteAddr()));
  }

  @GetMapping("/me")
  public UserAuthService.Session me(HttpServletRequest request) {
    return auth.require(token(request));
  }

  @PostMapping("/logout")
  public ResponseEntity<Void> logout(HttpServletRequest request) {
    auth.logout(token(request));
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/register")
  public UserAuthService.RegistrationResult register(@RequestBody RegisterRequest request) {
    RegistrationConsent.require(request.agreementAccepted(), request.agreementVersions());
    return auth.register(request.email(), request.password(), request.verificationCode(), true, verification, request.invitationCode());
  }

  @PostMapping("/verification-codes")
  public ResponseEntity<Void> sendVerificationCode(@RequestBody VerificationCodeRequest request, HttpServletRequest http) {
    slider.verify("verification_code", request.email(), request.sliderChallengeId(), request.sliderX());
    verification.send(request.email(), http.getRemoteAddr());
    return ResponseEntity.noContent().build();
  }

  @PostMapping(value="/profile/email/verification-codes", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Void> sendEmailLinkCode(HttpServletRequest http, @RequestBody VerificationCodeRequest request) {
    String bearer = token(http);
    slider.verify("email_link",request.email(),request.sliderChallengeId(),request.sliderX());
    auth.sendEmailLinkCode(bearer,request.email(),http.getRemoteAddr(),verification);
    return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL,"private, no-store").build();
  }

  @PostMapping(value="/profile/email", consumes=MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<UserAuthService.RegistrationResult> linkEmail(HttpServletRequest http,
      @RequestBody com.fasterxml.jackson.databind.JsonNode body) {
    String bearer = token(http);
    if (!body.path("email").isTextual() || !body.path("password").isTextual())
      throw new UserAuthService.InvalidProfileException();
    if (!body.path("verificationCode").isTextual()) throw new UserAuthService.VerificationCodeInvalidException();
    var session = auth.linkEmail(bearer,body.get("email").textValue(),body.get("password").textValue(),
        body.get("verificationCode").textValue(),verification);
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"private, no-store").body(session);
  }

  @GetMapping("/profile")
  public UserAuthService.Profile profile(HttpServletRequest request) { return auth.profile(token(request)); }

  @PatchMapping("/profile/identity")
  public ResponseEntity<UserAuthService.Profile> updateIdentity(HttpServletRequest request, @RequestBody IdentityRequest body) {
    if (body == null) throw new UserAuthService.InvalidIdentityException();
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
        .body(auth.updateIdentity(token(request), body.nickname(), body.biography()));
  }

  @PatchMapping("/profile")
  public UserAuthService.Profile updateProfile(HttpServletRequest request, @RequestBody ProfileRequest requestBody) {
    return auth.updateProfile(token(request), requestBody.email(), requestBody.password(), requestBody.currentPassword());
  }

  @PostMapping(value = "/profile/password", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Void> updatePassword(HttpServletRequest request, @RequestBody PasswordRequest body) {
    auth.updatePassword(token(request), body.currentPassword(), body.newPassword());
    return ResponseEntity.noContent().build();
  }

  @PostMapping(value = "/profile/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public UserAuthService.Profile uploadAvatar(HttpServletRequest request, @RequestParam("file") MultipartFile file) {
    String bearer = token(request);
    if (file == null || file.isEmpty() || file.getSize() > 5 * 1024 * 1024) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "头像文件为空或超过 5 MB");
    String contentType = file.getContentType();
    if (!MediaType.IMAGE_PNG_VALUE.equals(contentType) && !MediaType.IMAGE_JPEG_VALUE.equals(contentType)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "头像仅支持 PNG 或 JPEG 图片");
    try {
      byte[] bytes = file.getBytes();
      var image = ImageIO.read(new ByteArrayInputStream(bytes));
      if (image == null || image.getWidth() < 1 || image.getHeight() < 1 || image.getWidth() > 4096 || image.getHeight() > 4096 || (long) image.getWidth() * image.getHeight() > 16_000_000L)
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片无法读取或尺寸超过限制");
      UUID userId = auth.require(bearer).userId();
      String key = "user-avatars/" + userId + "/" + UUID.randomUUID() + (MediaType.IMAGE_PNG_VALUE.equals(contentType) ? ".png" : ".jpg");
      String previous = auth.avatarKey(bearer);
      storage.put(key, new ByteArrayInputStream(bytes), bytes.length, contentType);
      try { auth.setAvatarKey(bearer, key); }
      catch (RuntimeException failure) { storage.delete(key); throw failure; }
      if (previous != null && !previous.equals(key)) {
        try { storage.delete(previous); } catch (RuntimeException ignored) { }
      }
      return auth.profile(bearer);
    } catch (IOException failure) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无法读取头像文件", failure);
    }
  }

  @GetMapping(value = "/profile/avatar", produces = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
  public ResponseEntity<InputStreamResource> avatar(HttpServletRequest request) {
    final String key;
    try { key = auth.avatarKey(token(request)); }
    catch (UserAuthService.UnauthorizedException unauthorized) { return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build(); }
    if (key == null || !storage.exists(key)) return ResponseEntity.notFound().build();
    MediaType type = key.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG;
    return ResponseEntity.ok().contentType(type).header(HttpHeaders.CACHE_CONTROL, "private, no-store")
        .header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(storage.get(key)));
  }

  @DeleteMapping("/profile/avatar")
  public ResponseEntity<Void> deleteAvatar(HttpServletRequest request) {
    String bearer = token(request);
    String key = auth.avatarKey(bearer);
    auth.clearAvatar(bearer);
    if (key != null) {
      try { storage.delete(key); } catch (RuntimeException ignored) { }
    }
    return ResponseEntity.noContent().build();
  }

  private String token(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return header.substring(7);
  }

  @JsonIgnoreProperties("agreementAccepted")
  public record LoginRequest(String username, String password, String sliderChallengeId, Integer sliderX) {}
  public record RegisterRequest(String email, String password, String verificationCode,
                                JsonNode agreementAccepted, JsonNode agreementVersions, String invitationCode) {}
  public record VerificationCodeRequest(String email, String sliderChallengeId, Integer sliderX) {}
  public record SliderChallengeRequest(String purpose, String binding) {}
  public record ProfileRequest(String email, String password, String currentPassword) {}
  public record IdentityRequest(String nickname, String biography) {}
  public record PasswordRequest(String currentPassword, String newPassword) {}
}
