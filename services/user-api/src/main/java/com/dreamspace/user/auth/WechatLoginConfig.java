package com.dreamspace.user.auth;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.security.WechatLoginOrigin;
import com.dreamspace.user.auth.WechatOAuthClient.Channel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class WechatLoginConfig implements VerifiedIdentity.Verifier<WechatFlows.Grant> {
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  final String callbackUrl;
  private final String origin;

  WechatLoginConfig(JdbcTemplate jdbc,
      @Value("${dream-space.user.credential-encryption-key:}") String key,
      @Value("${dream-space.user.credential-encryption-key-previous:}") String previous,
      @Value("${USER_PUBLIC_URL:}") String site) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(key,previous);
    this.callbackUrl = WechatLoginOrigin.callback(site);
    this.origin = callbackUrl.isEmpty() ? "" : callbackUrl.substring(0,callbackUrl.length()-WechatLoginOrigin.CALLBACK.length());
  }

  record Options(boolean website, boolean service) {}
  record Application(long revision, Channel channel, String appId, String secret) {
    @Override public String toString() { return "Application[redacted]"; }
  }
  private record Settings(long revision, boolean enabled, String website, String websiteKey,
                          String service, String serviceKey) {
    @Override public String toString() { return "Settings[redacted]"; }
  }

  private Settings read(boolean lock) {
    return jdbc.queryForObject("""
        select revision,enabled,website_app_id,website_secret_encrypted,service_app_id,service_secret_encrypted
          from system_wechat_login_settings where singleton
        """ + (lock ? " for share" : ""), (r,i) -> new Settings(
            r.getLong(1), r.getBoolean(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)));
  }

  Options options() {
    var settings = read(false);
    return new Options(app(settings,Channel.WEBSITE) != null, app(settings,Channel.SERVICE) != null);
  }

  void requireOrigin(String supplied) {
    if (origin.isEmpty() || !origin.equalsIgnoreCase(supplied)) throw disabled();
  }

  Application require(Channel channel, long revision, boolean lock) {
    Settings current = read(lock);
    if (revision != 0 && current.revision != revision) throw expired();
    Application application = app(current,channel);
    if (application == null) throw disabled();
    return application;
  }

  @Override public VerifiedIdentity verify(WechatFlows.Grant grant, VerifiedIdentity.Purpose purpose) {
    Application app = require(grant.channel(),grant.revision(),true);
    if (!app.appId().equals(grant.appId())) throw expired();
    return VerifiedIdentity.wechat(grant, purpose);
  }

  private Application app(Settings settings, Channel channel) {
    if (!settings.enabled || callbackUrl.isEmpty() || channel == null) return null;
    boolean web = channel == Channel.WEBSITE;
    String id = web ? settings.website : settings.service;
    String encrypted = web ? settings.websiteKey : settings.serviceKey;
    if (id.isEmpty() || encrypted == null) return null;
    try { return new Application(settings.revision,channel,id,cipher.decrypt(encrypted)); }
    catch (IllegalStateException unreadable) { return null; }
  }

  static ResponseStatusException disabled() {
    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"微信登录暂不可用，请使用邮箱登录");
  }
  static ResponseStatusException expired() {
    return new ResponseStatusException(HttpStatus.GONE,"微信授权已失效，请重新授权");
  }
  static ResponseStatusException conflict() {
    return new ResponseStatusException(HttpStatus.CONFLICT,"微信身份与账号不匹配，请使用邮箱登录");
  }
  static ResponseStatusException inactive() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN,"账号不可用，无法使用微信登录");
  }
}
