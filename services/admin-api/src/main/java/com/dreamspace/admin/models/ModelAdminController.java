package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.admin.models.ModelConfigurationValidation.*;

@RestController
@RequestMapping("/api/admin/models")
public class ModelAdminController {
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;

  public ModelAdminController(JdbcTemplate jdbc, String secret) {
    this(jdbc, secret, "");
  }

  @Autowired
  public ModelAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String secret,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(secret, previousKeys);
  }

  /** Re-encrypt all stored credentials atomically; no credential material is returned or logged. */
  @PostMapping("/credentials/reencrypt")
  @Transactional
  public Map<String, Object> reencryptCredentials(
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    try {
      cipher.validateConfiguration();
    } catch (IllegalStateException invalidKeyring) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "凭据加密密钥配置无效，未修改任何凭据");
    }

    var stored = jdbc.query("select id,encrypted_secret from provider_credentials order by id for update",
        (rs, rowNum) -> new StoredCredential(rs.getObject("id", UUID.class), rs.getString("encrypted_secret")));
    var replacements = new java.util.ArrayList<StoredCredential>(stored.size());
    try {
      // Prepare every replacement first. A single undecryptable record aborts before the first write.
      for (StoredCredential credential : stored) {
        replacements.add(new StoredCredential(credential.id(), cipher.reencrypt(credential.encryptedSecret())));
      }
    } catch (IllegalStateException invalidCredential) {
      throw new ResponseStatusException(HttpStatus.CONFLICT,
          "存在无法解密的模型凭据，未修改任何凭据；请先确认旧密钥配置", invalidCredential);
    }

    jdbc.batchUpdate("update provider_credentials set encrypted_secret=? where id=?",
        replacements, 250, (ps, credential) -> {
          ps.setString(1, credential.encryptedSecret());
          ps.setObject(2, credential.id());
        });
    int updatedCount = replacements.size();
    jdbc.update("insert into credential_rotation_audits(employee_no,updated_count) values(?,?)",
        employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo, updatedCount);
    return Map.of("updatedCount", updatedCount);
  }

  private record StoredCredential(UUID id, String encryptedSecret) {}

  @GetMapping
  public Object list() {
    // Never select encrypted_secret or a credential fingerprint in a browser-facing response.
    return jdbc.queryForList("""
        select m.id model_id,p.code provider_code,p.name provider_name,m.code model_code,
               m.display_name,m.provider_model_id,m.capabilities::text capabilities,m.status model_status,
               e.id endpoint_id,e.role,e.node_name,e.protocol,e.base_url,e.timeout_ms,e.max_retries,
               e.health_status,e.enabled,
               (c.id is not null and c.status='active') credential_configured
        from models m join model_providers p on p.id=m.provider_id
        left join model_endpoints e on e.model_id=m.id
        left join provider_credentials c on c.id=e.credential_id and c.provider_id=m.provider_id
        order by m.code,case when e.role='primary' then 0 else 1 end
        """);
  }

  /** Compatibility entry point for controller-level callers. Keep the same transaction boundary as HTTP requests. */
  @Transactional
  public Object configuration(String modelCode, ConfigurationRequest request) {
    return configuration(modelCode, request, null);
  }

  /** One form submission, one transaction: provider, model and both nodes cannot be saved halfway. */
  @PutMapping("/configurations/{modelCode}")
  @Transactional
  public Object configuration(@PathVariable String modelCode, @RequestBody ConfigurationRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null || request.provider() == null || request.primary() == null || request.backup() == null
        || request.enabled() == null || request.referenceImage() == null) throw bad("必须填写厂商、主备节点、支持能力和启用状态");
    String normalizedCode = code(modelCode, "内部模型编码");
    String targetCode = request.code() == null || request.code().isBlank() ? normalizedCode : code(request.code(), "内部模型编码");
    // Validate both nodes before any writes, and still keep all writes in the outer transaction.
    validateNode(request.primary());
    validateNode(request.backup());
    provider(request.provider());
    String beforeState = configurationSnapshot(normalizedCode);
    if (!normalizedCode.equals(targetCode)) {
      UUID existing = findId("select id from models where code=? for update", normalizedCode, "模型不存在");
      if (jdbc.queryForObject("select count(*) from models where code=?", Long.class, targetCode) > 0) {
        throw bad("内部模型编码已存在");
      }
      jdbc.update("update models set code=? where id=?", targetCode, existing);
    }
    Map<String, Object> saved = model(new ModelRequest(request.provider().code(), targetCode,
        request.displayName(), request.providerModelId()));
    UUID modelId = (UUID) saved.get("id");
    if (request.enabled()) {
      // Saving an enabled configuration also selects it as the sole active model.
      jdbc.update("update models set status='disabled' where id<>?", modelId);
      jdbc.update("update model_endpoints set enabled=false where model_id<>?", modelId);
    }
    jdbc.update("update models set capabilities=?::jsonb,status=? where id=?",
        "{\"textToImage\":true,\"referenceImage\":" + request.referenceImage() + "}",
        request.enabled() ? "active" : "disabled", modelId);
    saveNode(targetCode, "primary", request.primary(), request.enabled());
    saveNode(targetCode, "backup", request.backup(), request.enabled());
    recordConfigurationAudit(targetCode, employeeNo, beforeState, configurationSnapshot(targetCode));
    return Map.of("id", modelId, "code", targetCode);
  }

  @PostMapping("/providers")
  @Transactional
  public Map<String, Object> provider(@RequestBody ProviderRequest request) {
    if (request == null) throw bad("缺少厂商配置");
    String providerCode = code(request.code(), "厂商编码");
    UUID id = jdbc.queryForObject("""
        insert into model_providers(code,name,protocol) values(?,?,?)
        on conflict(code) do update set name=excluded.name,protocol=excluded.protocol returning id
        """, UUID.class, providerCode, text(request.name(), 128, "厂商名称"), protocol(request.protocol()));
    return Map.of("id", id, "code", providerCode);
  }

  @PostMapping("/models")
  @Transactional
  public Map<String, Object> model(@RequestBody ModelRequest request) {
    if (request == null) throw bad("缺少模型配置");
    String providerCode = code(request.providerCode(), "厂商编码");
    String modelCode = code(request.code(), "内部模型编码");
    String displayName = text(request.displayName(), 128, "模型显示名称");
    String modelName = text(request.providerModelId(), 128, "厂商模型名称");
    UUID providerId = findId("select id from model_providers where code=?", providerCode, "厂商不存在");
    var previous = jdbc.queryForList("select id,provider_id from models where code=? for update", modelCode);
    UUID id = jdbc.queryForObject("""
        insert into models(provider_id,code,display_name,provider_model_id,status) values(?,?,?,?,'disabled')
        on conflict(code) do update set provider_id=excluded.provider_id,
          display_name=excluded.display_name,provider_model_id=excluded.provider_model_id returning id
        """, UUID.class, providerId, modelCode, displayName, modelName);
    if (!previous.isEmpty() && !providerId.equals(previous.getFirst().get("provider_id"))) {
      // Legacy single-resource API must not leave old credentials enabled under a different provider.
      jdbc.update("update model_endpoints set enabled=false,health_status='unknown' where model_id=?", id);
    }
    return Map.of("id", id, "code", modelCode);
  }

  @PostMapping("/endpoints")
  @Transactional
  public Map<String, Object> endpoint(@RequestBody EndpointRequest request) {
    if (request == null) throw bad("缺少节点配置");
    return saveEndpoint(request, null);
  }

  private void saveNode(String modelCode, String role, NodeRequest node, boolean enabled) {
    saveEndpoint(new EndpointRequest(modelCode, role, node.nodeName(), node.protocol(), node.baseUrl(),
        node.apiKey(), node.timeoutMs(), node.maxRetries()), enabled);
  }

  private Map<String, Object> saveEndpoint(EndpointRequest request, Boolean enabled) {
    String modelCode = code(request.modelCode(), "内部模型编码");
    String nodeRole = role(request.role());
    NodeRequest node = new NodeRequest(request.nodeName(), request.protocol(), request.baseUrl(),
        request.apiKey(), request.timeoutMs(), request.maxRetries());
    validateNode(node);
    String url = baseUrl(node.baseUrl());
    String key = apiKey(node.apiKey());
    UUID modelId = findId("select id from models where code=? for update", modelCode, "模型不存在");
    UUID providerId = findId("select provider_id from models where id=?", modelId, "模型不存在");
    var existing = jdbc.queryForList("""
        select e.credential_id,e.base_url,e.protocol,c.provider_id,c.status credential_status
        from model_endpoints e left join provider_credentials c on c.id=e.credential_id
        where e.model_id=? and e.role=?
        """, modelId, nodeRole);
    UUID credential = null;
    if (key != null) {
      String encrypted;
      try { encrypted = cipher.encrypt(key); }
      catch (IllegalStateException unavailable) {
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "凭据加密未就绪，请配置服务端部署密钥后重试");
      }
      credential = jdbc.queryForObject("""
          insert into provider_credentials(provider_id,encrypted_secret,fingerprint) values(?,?,?) returning id
          """, UUID.class, providerId, encrypted, sha(key));
    } else if (!existing.isEmpty()) {
      var previous = existing.getFirst();
      // Retaining a key must never silently send it to a newly edited host/provider/protocol.
      if (!url.equals(previous.get("base_url")) || !node.protocol().equals(previous.get("protocol"))
          || !providerId.equals(previous.get("provider_id"))) throw bad("变更厂商、API 地址或协议时必须重新填写 API Key");
      if ("active".equals(previous.get("credential_status"))) credential = (UUID) previous.get("credential_id");
    }
    if (credential == null) throw bad("新节点或失效凭据必须填写 API Key");
    UUID id = jdbc.queryForObject("""
        insert into model_endpoints(model_id,credential_id,role,node_name,protocol,base_url,timeout_ms,max_retries,enabled)
        values(?,?,?,?,?,?,?,?,coalesce(?,true))
        on conflict(model_id,role) do update set credential_id=excluded.credential_id,
          node_name=excluded.node_name,protocol=excluded.protocol,base_url=excluded.base_url,
          timeout_ms=excluded.timeout_ms,max_retries=excluded.max_retries,
          enabled=coalesce(?,model_endpoints.enabled),health_status='unknown',last_checked_at=null,last_failure_reason=null
        returning id
        """, UUID.class, modelId, credential, nodeRole, text(node.nodeName(), 128, "节点名称"),
        node.protocol(), url, timeout(node.timeoutMs()), retries(node.maxRetries()), enabled, enabled);
    return Map.of("id", id, "role", nodeRole);
  }

  @GetMapping("/configuration-audits")
  public Object configurationAudits(@RequestParam(defaultValue="50") int limit) {
    int safe = Math.max(1, Math.min(limit, 200));
    return jdbc.queryForList("select id,model_code,changed_by,before_state,after_state,created_at from model_configuration_audits order by created_at desc limit " + safe);
  }

  private String configurationSnapshot(String modelCode) {
    try {
      return jdbc.queryForObject("""
        select jsonb_build_object('code',m.code,'displayName',m.display_name,'providerModelId',m.provider_model_id,
          'status',m.status,'providerCode',p.code,
          'endpoints',coalesce(jsonb_agg(jsonb_build_object('role',e.role,'nodeName',e.node_name,'protocol',e.protocol,
            'baseUrl',e.base_url,'timeoutMs',e.timeout_ms,'maxRetries',e.max_retries,'enabled',e.enabled)
            order by case when e.role='primary' then 0 else 1 end) filter (where e.id is not null),'[]'::jsonb))::text
        from models m join model_providers p on p.id=m.provider_id left join model_endpoints e on e.model_id=m.id
        where m.code=? group by m.code,m.display_name,m.provider_model_id,m.status,p.code
        """, String.class, modelCode);
    } catch (EmptyResultDataAccessException missing) { return null; }
  }

  private void recordConfigurationAudit(String modelCode, String employeeNo, String beforeState, String afterState) {
    if (afterState == null) return;
    jdbc.update("insert into model_configuration_audits(model_code,changed_by,before_state,after_state) values(?,?,?::jsonb,?::jsonb)",
      modelCode, employeeNo, beforeState, afterState);
  }

  /**
   * Selects the single model used by the generation worker. Enabling one model
   * atomically disables every other model; disabling is also allowed so the
   * platform can be left without an active model while it is being configured.
   */
  @DeleteMapping("/{id}")
  @Transactional
  public void deleteModel(@PathVariable UUID id) {
    var rows = jdbc.queryForList("select status from models where id=? for update", id);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "模型不存在");
    if ("active".equals(rows.getFirst().get("status"))) throw bad("启用中的模型不能删除，请先停用");
    Long historicalAttempts = jdbc.queryForObject(
        "select count(*) from task_attempts a join model_endpoints e on e.id=a.model_endpoint_id where e.model_id=?",
        Long.class, id);
    if (historicalAttempts != null && historicalAttempts > 0) {
      throw bad("该模型已被历史任务使用，不能删除，请停用");
    }
    var credentials = jdbc.queryForList("select credential_id from model_endpoints where model_id=?", id);
    jdbc.update("delete from model_endpoints where model_id=?", id);
    if (jdbc.update("delete from models where id=?", id) != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "模型不存在");
    for (var credential : credentials) {
      jdbc.update("delete from provider_credentials c where c.id=? and not exists (select 1 from model_endpoints e where e.credential_id=c.id)", credential.get("credential_id"));
    }
  }

  public void toggleModel(UUID id, ToggleRequest request) { toggleModel(id, request, null); }

  @PatchMapping("/{id}")
  @Transactional
  public void toggleModel(@PathVariable UUID id, @RequestBody ToggleRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null || request.enabled() == null) throw bad("必须填写启用状态");
    String modelCode = jdbc.query("select code from models where id=?", rs -> rs.next() ? rs.getString(1) : null, id);
    String beforeState = modelCode == null ? null : configurationSnapshot(modelCode);
    // Lock the model rows before changing the active set so concurrent admin
    // clicks cannot leave two models enabled. The partial unique index is the
    // database-level last line of defence.
    jdbc.queryForList("select id from models for update");
    if (jdbc.queryForObject("select count(*) from models where id=?", Long.class, id) == 0L) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "模型不存在");
    }
    if (request.enabled()) {
      jdbc.update("update models set status='disabled'");
      jdbc.update("update models set status='active' where id=?", id);
      jdbc.update("update model_endpoints set enabled=true where model_id=?", id);
    } else {
      jdbc.update("update models set status='disabled' where id=?", id);
      jdbc.update("update model_endpoints set enabled=false where model_id=?", id);
    }
    if (modelCode != null) recordConfigurationAudit(modelCode, employeeNo, beforeState, configurationSnapshot(modelCode));
  }

  @PatchMapping("/endpoints/{id}")
  @Transactional
  public void toggle(@PathVariable UUID id, @RequestBody ToggleRequest request) {
    if (request == null || request.enabled() == null) throw bad("必须填写启用状态");
    if (jdbc.update("update model_endpoints set enabled=? where id=?", request.enabled(), id) != 1) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在");
    }
  }

  private UUID findId(String sql, Object argument, String message) {
    try { return jdbc.queryForObject(sql, UUID.class, argument); }
    catch (EmptyResultDataAccessException missing) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, message); }
  }

  private static void validateNode(NodeRequest node) {
    text(node.nodeName(), 128, "节点名称"); protocol(node.protocol()); baseUrl(node.baseUrl());
    apiKey(node.apiKey()); timeout(node.timeoutMs()); retries(node.maxRetries());
  }

  private static String sha(String value) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
    catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("Credential fingerprint unavailable"); }
  }

  public record ProviderRequest(String code, String name, String protocol) {}
  public record ModelRequest(String providerCode, String code, String displayName, String providerModelId) {}
  public record EndpointRequest(String modelCode, String role, String nodeName, String protocol, String baseUrl,
      String apiKey, Integer timeoutMs, Integer maxRetries) {
    @Override public String toString() { return "EndpointRequest[credentials redacted]"; }
  }
  public record NodeRequest(String nodeName, String protocol, String baseUrl, String apiKey, Integer timeoutMs, Integer maxRetries) {
    @Override public String toString() { return "NodeRequest[credentials redacted]"; }
  }
  public record ConfigurationRequest(String code, ProviderRequest provider, String displayName, String providerModelId,
      Boolean referenceImage, Boolean enabled, NodeRequest primary, NodeRequest backup) {
    public ConfigurationRequest(ProviderRequest provider, String displayName, String providerModelId,
        Boolean referenceImage, Boolean enabled, NodeRequest primary, NodeRequest backup) {
      this(null, provider, displayName, providerModelId, referenceImage, enabled, primary, backup);
    }
  }
  public record ToggleRequest(Boolean enabled) {}
}
