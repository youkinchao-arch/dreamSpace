package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import java.net.URI;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Configuration storage for tag analysis only. It never writes to image-generation routing tables. */
@RestController
@RequestMapping("/api/admin/models/ai-tag-analysis")
public class AiTagModelAdminController {
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;

  public AiTagModelAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(activeKey, previousKeys);
  }

  @GetMapping
  public AiTagModelView get() {
    return jdbc.queryForObject("""
        select provider_code,provider_name,provider_model_id,protocol,base_url,
               encrypted_api_key,timeout_ms,max_retries,version,updated_by,updated_at
        from ai_tag_model_config where id=1
        """, (rs, row) -> view(rs.getString("provider_code"), rs.getString("provider_name"),
            rs.getString("provider_model_id"), rs.getString("protocol"), rs.getString("base_url"),
            rs.getString("encrypted_api_key") != null, rs.getInt("timeout_ms"), rs.getInt("max_retries"),
            rs.getLong("version"), rs.getString("updated_by"), rs.getObject("updated_at").toString()));
  }

  @PutMapping
  @Transactional
  public AiTagModelView save(@RequestBody AiTagModelRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null) throw bad("缺少 AI 标签分析模型配置");
    if (request.expectedVersion() == null || request.expectedVersion() < 1) throw bad("配置版本无效，请刷新后重试");
    var current = jdbc.queryForMap("select * from ai_tag_model_config where id=1 for update");
    long version = ((Number) current.get("version")).longValue();
    if (request.expectedVersion() != version) throw new ResponseStatusException(HttpStatus.CONFLICT, "标签分析模型配置已被其他管理员更新，请刷新后重试");

    String providerCode = identifier(request.providerCode(), "厂商编码");
    String providerName = text(request.providerName(), 128, "厂商名称");
    String modelId = text(request.providerModelId(), 128, "厂商模型名称");
    String protocol = request.protocol();
    if (!"openai_chat".equals(protocol) && !"custom".equals(protocol)) throw bad("协议类型无效");
    String baseUrl = baseUrl(request.baseUrl());
    Integer timeout = request.timeoutMs();
    Integer retries = request.maxRetries();
    if (timeout == null || timeout < 1000 || timeout > 300000 || retries == null || retries < 0 || retries > 5) throw bad("超时和重试次数超出允许范围");
    String suppliedKey = safeKey(request.apiKey());
    boolean keyExists = current.get("encrypted_api_key") != null;
    boolean targetChanged = !providerCode.equals(current.get("provider_code"))
        || !protocol.equals(current.get("protocol")) || !baseUrl.equals(current.get("base_url"));
    if (suppliedKey == null && (!keyExists || targetChanged)) throw bad("首次配置或变更厂商、协议、API 地址时必须填写 API Key");
    String encrypted = suppliedKey == null ? String.valueOf(current.get("encrypted_api_key")) : encrypt(suppliedKey);
    String actor = employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo;
    String before = snapshot(current);
    jdbc.update("""
        update ai_tag_model_config set provider_code=?,provider_name=?,provider_model_id=?,protocol=?,base_url=?,
          encrypted_api_key=?,timeout_ms=?,max_retries=?,version=version+1,updated_by=?,updated_at=now()
        where id=1
        """, providerCode, providerName, modelId, protocol, baseUrl, encrypted, timeout, retries, actor);
    Map<String,Object> afterRow = jdbc.queryForMap("select * from ai_tag_model_config where id=1");
    String after = snapshot(afterRow);
    jdbc.update("insert into ai_tag_model_configuration_audits(id,changed_by,before_state,after_state) values(?,?,?::jsonb,?::jsonb)", UUID.randomUUID(), actor, before, after);
    return view(providerCode, providerName, modelId, protocol, baseUrl, true, timeout, retries, version + 1,
        actor, String.valueOf(afterRow.get("updated_at")));
  }

  private AiTagModelView view(String providerCode, String providerName, String modelId, String protocol,
      String baseUrl, boolean keyConfigured, int timeout, int retries, long version, String updatedBy, String updatedAt) {
    boolean complete = !providerCode.isBlank() && !providerName.isBlank() && !modelId.isBlank()
        && !baseUrl.isBlank() && keyConfigured;
    return new AiTagModelView(providerCode, providerName, modelId, protocol, baseUrl, keyConfigured,
        complete, timeout, retries, version, updatedBy, updatedAt);
  }

  private String snapshot(Map<String,Object> row) {
    return "{\"providerCode\":\"" + safeJson(String.valueOf(row.get("provider_code")))
        + "\",\"providerName\":\"" + safeJson(String.valueOf(row.get("provider_name")))
        + "\",\"providerModelId\":\"" + safeJson(String.valueOf(row.get("provider_model_id")))
        + "\",\"protocol\":\"" + safeJson(String.valueOf(row.get("protocol")))
        + "\",\"baseUrl\":\"" + safeJson(String.valueOf(row.get("base_url")))
        + "\",\"keyConfigured\":" + (row.get("encrypted_api_key") != null)
        + ",\"timeoutMs\":" + row.get("timeout_ms") + ",\"maxRetries\":" + row.get("max_retries") + "}";
  }

  private String safeJson(String value) { return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " "); }
  private String identifier(String value, String label) {
    String normalized = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
    if (!normalized.matches("[a-z0-9][a-z0-9._-]{0,63}")) throw bad(label + "格式无效");
    return normalized;
  }
  private String text(String value, int max, String label) {
    String normalized = value == null ? "" : value.trim();
    if (normalized.isBlank() || normalized.length() > max || normalized.chars().anyMatch(Character::isISOControl)) throw bad(label + "无效");
    return normalized;
  }
  private String baseUrl(String value) {
    String normalized = value == null ? "" : value.trim();
    try {
      URI uri = URI.create(normalized);
      if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
          || normalized.length() > 2048 || normalized.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
      return normalized.replaceAll("/+$", "");
    } catch (RuntimeException invalid) { throw bad("API 地址必须是有效的 HTTP 或 HTTPS 地址，且不能包含账号、查询参数或片段"); }
  }
  private String safeKey(String value) {
    if (value == null || value.isBlank()) return null;
    String normalized = value.trim();
    if (normalized.length() > 4096 || normalized.chars().anyMatch(Character::isISOControl)) throw bad("API Key 格式无效");
    return normalized;
  }
  private String encrypt(String value) {
    try { return cipher.encrypt(value); }
    catch (RuntimeException unavailable) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "服务端凭据加密未就绪，无法保存 API Key"); }
  }
  private ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }

  public record AiTagModelRequest(String providerCode, String providerName, String providerModelId,
      String protocol, String baseUrl, String apiKey, Integer timeoutMs, Integer maxRetries, Long expectedVersion) {}
  public record AiTagModelView(String providerCode, String providerName, String providerModelId,
      String protocol, String baseUrl, boolean keyConfigured, boolean configured, int timeoutMs,
      int maxRetries, long version, String updatedBy, String updatedAt) {}
}
