package com.dreamspace.admin.settings;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.security.WechatLoginOrigin;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/system-settings/wechat-login")
public class WechatLoginSettingsController {
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final String callbackUrl;

  public WechatLoginSettingsController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String active,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previous,
      @Value("${USER_PUBLIC_URL:}") String origin) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(active, previous);
    this.callbackUrl = WechatLoginOrigin.callback(origin);
  }

  public record View(long version, boolean enabled, String callbackUrl, String websiteAppId,
                     boolean websiteSecretConfigured, String serviceAppId, boolean serviceSecretConfigured,
                     String updatedBy, Instant updatedAt) {}

  private record Application(String id, String encrypted) {
    @Override public String toString() { return "Application[redacted]"; }
  }
  private record Row(long version, boolean enabled, Application website, Application service,
                     String updatedBy, Instant updatedAt) {}

  private Row read(boolean lock) {
    return jdbc.queryForObject("""
        select revision,enabled,website_app_id,website_secret_encrypted,service_app_id,
               service_secret_encrypted,updated_by,updated_at
        from system_wechat_login_settings where singleton
        """ + (lock ? " for update" : ""), (r,i) -> new Row(
          r.getLong(1),r.getBoolean(2),new Application(r.getString(3),r.getString(4)),
          new Application(r.getString(5),r.getString(6)),r.getString(7),r.getTimestamp(8).toInstant()));
  }

  private ResponseEntity<View> expose(Row row) {
    return ResponseEntity.ok().header("Cache-Control","private, no-store").body(
        new View(row.version,row.enabled,callbackUrl,row.website.id,row.website.encrypted != null,
          row.service.id,row.service.encrypted != null,row.updatedBy,row.updatedAt));
  }

  @GetMapping public ResponseEntity<View> get() { return expose(read(false)); }

  @PutMapping @Transactional
  public ResponseEntity<View> save(@RequestBody JsonNode request,
      @RequestAttribute("dreamspace.admin.employeeNo") String actor) {
    JsonNode version = request.path("version");
    if (!request.path("enabled").isBoolean() || !version.isIntegralNumber()
        || !version.canConvertToLong() || version.longValue() < 1)
      throw bad("请刷新微信登录配置并检查开关与版本。");
    boolean enabled = request.get("enabled").booleanValue();
    if (enabled && callbackUrl.isEmpty()) throw bad("请先配置 HTTPS 用户站点地址 USER_PUBLIC_URL。");
    Row before = read(true);
    if (before.version != version.longValue())
      throw new ResponseStatusException(HttpStatus.CONFLICT,"微信登录配置已更新，请刷新后再保存。");
    Application website = application(request,"website",before.website,enabled);
    Application service = application(request,"service",before.service,enabled);
    if (enabled && website.id.isEmpty() && service.id.isEmpty())
      throw bad("请至少配置网站应用或已认证的服务号。");
    if (!website.id.isEmpty() && website.id.equals(service.id))
      throw bad("网站应用和服务号需要使用各自的 AppID。");
    boolean websiteChanged = !Objects.equals(before.website,website);
    boolean serviceChanged = !Objects.equals(before.service,service);
    if (before.enabled == enabled && !websiteChanged && !serviceChanged) return expose(before);
    jdbc.update("""
        update system_wechat_login_settings
        set enabled=?,website_app_id=?,website_secret_encrypted=?,service_app_id=?,service_secret_encrypted=?,
            revision=revision+1,updated_at=clock_timestamp(),updated_by=? where singleton
        """,enabled,website.id,website.encrypted,service.id,service.encrypted,actor);
    Row after = read(false);
    jdbc.update("""
        insert into wechat_login_setting_audits
        (revision,changed_by,before_enabled,after_enabled,website_changed,service_changed)
        values (?,?,?,?,?,?)
        """,after.version,actor,before.enabled,enabled,websiteChanged,serviceChanged);
    return expose(after);
  }

  private Application application(JsonNode request, String prefix, Application stored, boolean enabled) {
    JsonNode idNode = request.path(prefix+"AppId");
    JsonNode secretNode = request.path(prefix+"Secret");
    if (!idNode.isTextual() || (!secretNode.isMissingNode() && !secretNode.isTextual()))
      throw bad("请检查 AppID 和 AppSecret 的格式。");
    String id = idNode.textValue().strip();
    String secret = secretNode.asText("");
    if (id.isEmpty() && stored.id.isEmpty() && secret.isEmpty()) return stored;
    if (!id.matches("wx[a-zA-Z0-9]{16}")) throw bad("请填写完整的微信 AppID。");
    if (secret.isEmpty() && (!id.equals(stored.id) || stored.encrypted == null))
      throw bad("首次配置或修改 AppID 时，请填写对应的 AppSecret。");
    if (!secret.isEmpty() && !secret.matches("[!-~]{16,256}"))
      throw bad("请检查 AppSecret 长度和空格。");
    try {
      if (!secret.isEmpty()) return new Application(id,cipher.encrypt(secret));
      // A broken keyring must never prevent an emergency switch-off.
      if (enabled) cipher.decrypt(stored.encrypted);
      return stored;
    } catch (IllegalStateException invalid) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"无法使用微信登录凭据，请核对服务端加密配置。");
    }
  }

  private static ResponseStatusException bad(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);
  }

  @Order(0)
  @RestControllerAdvice(assignableTypes = WechatLoginSettingsController.class)
  public static class Errors extends SystemSettingsErrorHandler {}
}
