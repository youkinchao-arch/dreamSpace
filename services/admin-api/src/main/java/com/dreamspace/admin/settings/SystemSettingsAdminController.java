package com.dreamspace.admin.settings;

import com.dreamspace.shared.config.SiteBrand;
import com.dreamspace.shared.security.CredentialCipher;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

@RestController
@RequestMapping("/api/admin/system-settings")
public class SystemSettingsAdminController {
  private static final String EVENT = "verification_code";
  private static final Set<String> LANGUAGES = Set.of("zh-CN", "en");
  private static final Set<String> VARIABLES = Set.of("site_name", "code", "expire_minutes");
  private static final String ZH_SUBJECT = "{{site_name}} 邮箱验证码";
  private static final String EN_SUBJECT = "{{site_name}} email verification code";
  private static final String ZH_HTML = "<!doctype html><html><body style=\"margin:0;background:#f4f7f8;font-family:Arial,sans-serif;color:#25313b\"><div style=\"max-width:560px;margin:32px auto;background:#fff;border:1px solid #e3e9eb;border-radius:12px;overflow:hidden\"><div style=\"padding:24px 30px;background:#168875;color:#fff;font-size:22px;font-weight:700\">{{site_name}}</div><div style=\"padding:30px\"><h1 style=\"font-size:22px;margin:0 0 20px\">邮箱验证码</h1><p style=\"line-height:1.7\">您好，您正在注册账号。请输入以下验证码完成验证：</p><div style=\"margin:24px 0;padding:18px;background:#f1f8f6;border-radius:8px;text-align:center;font-size:32px;font-weight:700;letter-spacing:6px;color:#146f61\">{{code}}</div><p style=\"line-height:1.7;color:#66727d\">验证码 {{expire_minutes}} 分钟内有效。若非本人操作，请忽略此邮件。</p></div></div></body></html>";
  private static final String EN_HTML = "<!doctype html><html><body style=\"margin:0;background:#f4f7f8;font-family:Arial,sans-serif;color:#25313b\"><div style=\"max-width:560px;margin:32px auto;background:#fff;border:1px solid #e3e9eb;border-radius:12px;overflow:hidden\"><div style=\"padding:24px 30px;background:#168875;color:#fff;font-size:22px;font-weight:700\">{{site_name}}</div><div style=\"padding:30px\"><h1 style=\"font-size:22px;margin:0 0 20px\">Email verification code</h1><p style=\"line-height:1.7\">Use this code to verify your email address:</p><div style=\"margin:24px 0;padding:18px;background:#f1f8f6;border-radius:8px;text-align:center;font-size:32px;font-weight:700;letter-spacing:6px;color:#146f61\">{{code}}</div><p style=\"line-height:1.7;color:#66727d\">This code expires in {{expire_minutes}} minutes. Ignore this email if you did not request it.</p></div></div></body></html>";

  private final Semaphore testSlots = new Semaphore(2);
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final String siteName;

  public SystemSettingsAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys,
      @Value("${dream-space.site-name:}") String siteName) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(activeKey, previousKeys);
    this.siteName = SiteBrand.displayName(siteName, SiteBrand.NAME);
  }

  @GetMapping("/mail")
  public MailSettingsResponse mailSettings() {
    Map<String,Object> row = jdbc.queryForMap("select smtp_host,smtp_port,smtp_username,encrypted_password,from_email,from_name,tls_mode,updated_at from system_mail_settings where id=1");
    return new MailSettingsResponse(text(row.get("smtp_host")), ((Number) row.get("smtp_port")).intValue(),
        text(row.get("smtp_username")), row.get("encrypted_password") != null,
        text(row.get("from_email")), SiteBrand.displayName(text(row.get("from_name")), siteName), text(row.get("tls_mode")), text(row.get("updated_at")));
  }

  @PutMapping("/mail")
  @Transactional
  public MailSettingsResponse saveMailSettings(@RequestBody MailSettingsRequest request, jakarta.servlet.http.HttpServletRequest http) {
    validateMail(request);
    String encrypted = null;
    if (request.password() != null && !request.password().isBlank()) {
      try { encrypted = cipher.encrypt(request.password()); }
      catch (RuntimeException unavailable) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "服务端凭据加密未配置，无法保存 SMTP 密码"); }
    }
    jdbc.update("""
        update system_mail_settings set smtp_host=?,smtp_port=?,smtp_username=?,
        encrypted_password=coalesce(?,encrypted_password),from_email=?,from_name=?,tls_mode=?,updated_by=?,updated_at=now()
        where id=1
        """, request.host().trim(), request.port(), safe(request.username()), encrypted,
        request.fromEmail().trim(), SiteBrand.displayName(request.fromName(), siteName), request.tlsMode(), actor(http));
    return mailSettings();
  }

  @PostMapping("/mail/test-connection")
  public TestResult testConnection(@RequestBody MailSettingsRequest request) {
    MailTransport transport = transport(request);
    acquireTestSlot();
    try { transport.sender().testConnection(); return new TestResult(true, "SMTP 连接与认证成功。"); }
    catch (Exception failure) { throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "SMTP 连接失败，请检查主机、端口、账号、密码和 TLS 设置"); }
    finally { testSlots.release(); }
  }

  @PostMapping("/mail/test-email")
  public TestResult testEmail(@RequestBody TestEmailRequest request) {
    if (request == null || request.settings() == null || request.recipient() == null || !validEmail(request.recipient()))
      throw bad("请填写有效的测试收件邮箱");
    ensureLanguage(request.language());
    validateTemplate(request.template());
    MailTransport transport = transport(request.settings());
    TemplateRequest template = request.template();
    acquireTestSlot();
    try {
      var message = transport.sender().createMimeMessage();
      var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(new InternetAddress(transport.fromEmail(), transport.fromName(), StandardCharsets.UTF_8.name()));
      helper.setTo(request.recipient().trim());
      helper.setSubject(render(template.subject(), "123456", 10, false));
      helper.setText("测试邮件预览：验证码 123456，10 分钟内有效。", render(template.htmlBody(), "123456", 10, true));
      transport.sender().send(message);
      return new TestResult(true, "测试邮件已提交至 SMTP 服务器，请检查收件箱或垃圾邮件。");
    } catch (ResponseStatusException known) { throw known; }
    catch (Exception failure) { throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "测试邮件发送失败，请检查 SMTP 配置和收件邮箱"); }
    finally { testSlots.release(); }
  }

  @GetMapping("/mail/templates/{language}")
  public TemplateResponse template(@PathVariable String language) {
    ensureLanguage(language);
    Map<String,Object> row = jdbc.queryForMap("select subject,html_body,updated_by,updated_at from system_email_templates where event=? and language=?", EVENT, language);
    return new TemplateResponse(EVENT, language, text(row.get("subject")), text(row.get("html_body")), text(row.get("updated_by")), text(row.get("updated_at")));
  }

  @PutMapping("/mail/templates/{language}")
  @Transactional
  public TemplateResponse saveTemplate(@PathVariable String language, @RequestBody TemplateRequest request,
      jakarta.servlet.http.HttpServletRequest http) {
    ensureLanguage(language); validateTemplate(request);
    jdbc.update("update system_email_templates set subject=?,html_body=?,updated_by=?,updated_at=now() where event=? and language=?",
        request.subject().trim(), request.htmlBody(), actor(http), EVENT, language);
    return template(language);
  }

  @PostMapping("/mail/templates/{language}/restore")
  public TemplateResponse restoreTemplate(@PathVariable String language, jakarta.servlet.http.HttpServletRequest http) {
    ensureLanguage(language);
    Template value = defaults(language);
    return new TemplateResponse(EVENT, language, value.subject(), value.htmlBody(), "", "");
  }

  private MailTransport transport(MailSettingsRequest request) {
    validateMail(request);
    String password = request.password() == null || request.password().isBlank() ? savedPassword() : request.password();
    if (request.username() != null && !request.username().isBlank() && (password == null || password.isBlank()))
      throw bad("SMTP 密码尚未配置");
    JavaMailSenderImpl sender = newSender();
    sender.setHost(request.host().trim()); sender.setPort(request.port()); sender.setUsername(safe(request.username()));
    sender.setPassword(password == null ? "" : password); sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
    var properties = sender.getJavaMailProperties();
    properties.put("mail.smtp.auth", Boolean.toString(request.username() != null && !request.username().isBlank()));
    properties.put("mail.smtp.connectiontimeout", "5000"); properties.put("mail.smtp.timeout", "8000"); properties.put("mail.smtp.writetimeout", "8000");
    properties.put("mail.smtp.ssl.checkserveridentity", "true");
    properties.put("mail.smtp.ssl.enable", Boolean.toString("ssl".equals(request.tlsMode())));
    properties.put("mail.smtp.starttls.enable", Boolean.toString("starttls".equals(request.tlsMode())));
    properties.put("mail.smtp.starttls.required", Boolean.toString("starttls".equals(request.tlsMode())));
    return new MailTransport(sender, request.fromEmail().trim(), SiteBrand.displayName(request.fromName(), siteName));
  }

  private String savedPassword() {
    Object encrypted = jdbc.queryForObject("select encrypted_password from system_mail_settings where id=1", Object.class);
    if (encrypted == null) return "";
    try { return cipher.decrypt(String.valueOf(encrypted)); }
    catch (RuntimeException unavailable) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "SMTP 密码无法解密，请重新保存邮件配置"); }
  }

  protected JavaMailSenderImpl newSender() { return new JavaMailSenderImpl(); }

  private void acquireTestSlot() {
    if (!testSlots.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "邮件测试正在进行，请稍后重试");
  }

  private String render(String source, String code, int minutes, boolean html) {
    return source.replace("{{site_name}}", html ? escapeHtml(siteName) : siteName.replace("\r", "").replace("\n", "")).replace("{{code}}", code)
        .replace("{{expire_minutes}}", Integer.toString(minutes));
  }

  private static void validateMail(MailSettingsRequest r) {
    if (r == null || r.host() == null || r.host().isBlank() || r.host().length() > 255
        || !r.host().trim().matches("[a-zA-Z0-9.:-]+") || r.port() < 1 || r.port() > 65535
        || r.username() == null || r.fromEmail() == null || !validEmail(r.fromEmail())
        || r.fromName() == null || r.fromName().length() > 120 || r.tlsMode() == null
        || !Set.of("none","starttls","ssl").contains(r.tlsMode())) throw bad("邮件服务器配置格式无效");
    if (r.username().length() > 320 || (r.password() != null && r.password().length() > 2048)
        || r.username().matches("(?s).*[\\r\\n].*") || r.fromName().matches("(?s).*[\\r\\n].*")) throw bad("邮件服务器配置格式无效");
  }

  static void validateTemplate(TemplateRequest r) {
    if (r == null || r.subject() == null || r.subject().isBlank() || r.subject().length() > 200
        || r.subject().contains("\r") || r.subject().contains("\n")
        || r.htmlBody() == null || r.htmlBody().isBlank()
        || r.htmlBody().getBytes(StandardCharsets.UTF_8).length > 40000) throw bad("邮件模板不能为空或超出长度限制");
    String combined = r.subject() + "\n" + r.htmlBody();
    Matcher matcher = Pattern.compile("\\{\\{([^}]+)}}").matcher(combined);
    StringBuffer remaining = new StringBuffer();
    while (matcher.find()) {
      if (!VARIABLES.contains(matcher.group(1))) throw bad("模板包含不支持的变量");
      matcher.appendReplacement(remaining, "");
    }
    matcher.appendTail(remaining);
    if (remaining.indexOf("{{") >= 0 || remaining.indexOf("}}") >= 0 || !r.htmlBody().contains("{{code}}"))
      throw bad("验证码模板必须包含 {{code}}，且变量格式必须正确");
    Set<String> tags = Set.of("html","head","body","title","meta","div","span","p","h1","h2","h3","h4","h5","h6","b","strong","em","i","u","br","hr","table","thead","tbody","tfoot","tr","td","th","ul","ol","li");
    Set<String> attrs = Set.of("style","class","id","lang","dir","align","valign","width","height","border","cellpadding","cellspacing","colspan","rowspan","charset");
    for (Element element : Jsoup.parse(r.htmlBody()).getAllElements()) {
      if (element.tagName().equals("#root")) continue;
      if (!tags.contains(element.normalName())) throw bad("模板只支持邮件排版 HTML，不能包含脚本、外链、图片或表单");
      for (var attribute : element.attributes()) {
        if (!attrs.contains(attribute.getKey().toLowerCase())) throw bad("模板包含不支持的 HTML 属性");
        if (attribute.getKey().equalsIgnoreCase("style") && !safeStyle(attribute.getValue())) throw bad("模板样式包含不支持的内容");
        if (attribute.getValue().contains("{{")) throw bad("模板变量只能放在正文文本中");
      }
    }
  }

  private static boolean safeStyle(String css) {
    String normalized = css.toLowerCase(java.util.Locale.ROOT);
    return !normalized.contains("url") && !normalized.contains("expression") && !normalized.contains("javascript")
        && !normalized.contains("@") && !normalized.contains("\\") && !normalized.contains("/*") && !normalized.contains("behavior");
  }

  private static Template defaults(String language) { return "en".equals(language) ? new Template(EN_SUBJECT, EN_HTML) : new Template(ZH_SUBJECT, ZH_HTML); }
  private static void ensureLanguage(String language) { if (!LANGUAGES.contains(language)) throw bad("邮件语言无效"); }
  private static boolean validEmail(String email) { try { InternetAddress address = new InternetAddress(email.trim(), true); address.validate(); return email.length() <= 320 && !email.contains("\r") && !email.contains("\n") && address.getAddress().equals(email.trim()) && address.getAddress().contains("@"); } catch (Exception invalid) { return false; } }
  private static String actor(jakarta.servlet.http.HttpServletRequest request) { Object value = request.getAttribute("dreamspace.admin.employeeNo"); return value == null ? "unknown" : String.valueOf(value); }
  private static String safe(String value) { return value == null ? "" : value.trim(); }
  private static String text(Object value) { return value == null ? "" : String.valueOf(value); }
  private static String escapeHtml(String value) { return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;"); }
  private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }

  private record MailTransport(JavaMailSenderImpl sender, String fromEmail, String fromName) {}
  private record Template(String subject, String htmlBody) {}
  public record MailSettingsRequest(String host, int port, String username, String password, String fromEmail, String fromName, String tlsMode) {
    @Override public String toString() { return "MailSettingsRequest[credentials redacted]"; }
  }
  public record MailSettingsResponse(String host, int port, String username, boolean passwordConfigured,
      String fromEmail, String fromName, String tlsMode, String updatedAt) {}
  public record TestEmailRequest(MailSettingsRequest settings, String recipient, String language, TemplateRequest template) {}
  public record TestResult(boolean success, String message) {}
  public record TemplateRequest(String subject, String htmlBody) {}
  public record TemplateResponse(String event, String language, String subject, String htmlBody, String updatedBy, String updatedAt) {}
}
