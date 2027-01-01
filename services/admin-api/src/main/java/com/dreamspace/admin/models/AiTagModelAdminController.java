package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.tags.TagAnalysisClient;
import com.dreamspace.shared.tags.TagAnalysisProtocol;
import java.net.URI;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Configuration storage for tag analysis only. It never writes to image-generation routing tables. */
@RestController
@RequestMapping("/api/admin/models/ai-tag-analysis")
public class AiTagModelAdminController {
  // Keep the sanitized model error code ahead of the global auth fallback.
  @Order(0)
  @RestControllerAdvice(assignableTypes = AiTagModelAdminController.class)
  public static class Errors extends ModelAdminErrorHandler {}

  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final Semaphore probes = new Semaphore(1);
  private static final String SAMPLE = "一只橘猫坐在窗台上，清晨的阳光洒进房间，水彩插画，温暖柔和的色调。";

  public AiTagModelAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(activeKey, previousKeys);
  }

  /** Legacy singleton read kept for rollback and older internal callers. */
  @GetMapping("/legacy")
  public AiTagModelView get() {
    return jdbc.queryForObject("""
        select provider_code,provider_name,provider_model_id,protocol,base_url,
               encrypted_api_key,timeout_ms,max_retries,version,updated_by,updated_at
        from ai_tag_model_config where id=1
        """, (rs, row) -> view(rs.getString("provider_code"), rs.getString("provider_name"),
            rs.getString("provider_model_id"), rs.getString("protocol"), rs.getString("base_url"),
            hasKey(rs.getString("encrypted_api_key")), rs.getInt("timeout_ms"), rs.getInt("max_retries"),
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
    String protocol = protocol(request.protocol());
    String baseUrl = baseUrl(request.baseUrl(), protocol);
    Integer timeout = request.timeoutMs();
    Integer retries = request.maxRetries();
    if (timeout == null || timeout < 1000 || timeout > 300000 || retries == null || retries < 0 || retries > 5) throw bad("超时和重试次数超出允许范围");
    String encrypted = updatedKey(current, providerCode, protocol, baseUrl, request.apiKey());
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

  @GetMapping
  public List<AiTagModelConfigView> listConfigs() {
    return jdbc.query("""
        select id,display_name,model_code,provider_code,provider_name,provider_model_id,
               protocol,base_url,encrypted_api_key,timeout_ms,max_retries,status,version,
               updated_by,updated_at
        from ai_tag_model_configs
        order by case when status='active' then 0 else 1 end, display_name, model_code
        """, (rs, row) -> configView(rs));
  }

  @PostMapping
  @Transactional
  public AiTagModelConfigView createConfig(@RequestBody AiTagModelConfigRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    validateConfigRequest(request, true);
    boolean analyzing = lockAnalysisSettings();
    validateActiveModel(analyzing, false, request.enabled(), request.protocol());
    String actor = actor(employeeNo);
    String modelCode = identifier(request.modelCode(), "内部模型编码");
    if (jdbc.queryForObject("select count(*) from ai_tag_model_configs where model_code=?", Long.class, modelCode) > 0) {
      throw bad("内部模型编码已存在");
    }
    String id = UUID.randomUUID().toString();
    String displayName = text(request.displayName(), 128, "模型显示名称");
    String providerCode = identifier(request.providerCode(), "厂商编码");
    String providerName = text(request.providerName(), 128, "厂商名称");
    String modelId = text(request.providerModelId(), 128, "厂商模型名称");
    String protocol = protocol(request.protocol());
    String baseUrl = baseUrl(request.baseUrl(), protocol);
    int timeout = timeout(request.timeoutMs());
    int retries = retries(request.maxRetries());
    String encrypted = encrypt(requiredKey(request.apiKey()));
    String status = Boolean.TRUE.equals(request.enabled()) ? "active" : "disabled";
    String before = null;
    if ("active".equals(status)) deactivateCurrent(actor);
    jdbc.update("""
        insert into ai_tag_model_configs(id,display_name,model_code,provider_code,provider_name,
          provider_model_id,protocol,base_url,encrypted_api_key,timeout_ms,max_retries,status,
          version,updated_by,updated_at)
        values(?::uuid,?,?,?,?,?,?,?,?,?,?,?,1,?,now())
        """, id, displayName, modelCode, providerCode, providerName, modelId, protocol, baseUrl,
        encrypted, timeout, retries, status, actor);
    AiTagModelConfigView after = configById(UUID.fromString(id));
    audit(UUID.fromString(id), modelCode, actor, before, snapshot(after));
    syncLegacySingleton();
    return after;
  }

  @PutMapping("/{id}")
  @Transactional
  public AiTagModelConfigView updateConfig(@PathVariable UUID id, @RequestBody AiTagModelConfigRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    validateConfigRequest(request, false);
    boolean analyzing = lockAnalysisSettings();
    String actor = actor(employeeNo);
    Map<String,Object> current = configRow(id);
    long currentVersion = ((Number) current.get("version")).longValue();
    if (request.expectedVersion() == null || request.expectedVersion() != currentVersion) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "标签分析模型配置已被其他管理员更新，请刷新后重试");
    }
    String modelCode = identifier(request.modelCode(), "内部模型编码");
    Long duplicate = jdbc.queryForObject("select count(*) from ai_tag_model_configs where model_code=? and id<>?", Long.class, modelCode, id);
    if (duplicate != null && duplicate > 0) throw bad("内部模型编码已存在");
    String providerCode = identifier(request.providerCode(), "厂商编码");
    String providerName = text(request.providerName(), 128, "厂商名称");
    String providerModelId = text(request.providerModelId(), 128, "厂商模型名称");
    String protocol = protocol(request.protocol());
    String baseUrl = baseUrl(request.baseUrl(), protocol);
    int timeout = timeout(request.timeoutMs());
    int retries = retries(request.maxRetries());
    String encrypted = updatedKey(current, providerCode, protocol, baseUrl, request.apiKey());
    String before = snapshot(current);
    String status = Boolean.TRUE.equals(request.enabled()) ? "active" : "disabled";
    boolean active = "active".equals(current.get("status"));
    validateActiveModel(analyzing, active, request.enabled(), protocol);
    if (!active && request.enabled()) deactivateCurrent(actor);
    jdbc.update("""
        update ai_tag_model_configs set display_name=?,model_code=?,provider_code=?,provider_name=?,
          provider_model_id=?,protocol=?,base_url=?,encrypted_api_key=?,timeout_ms=?,max_retries=?,
          status=?,version=version+1,updated_by=?,updated_at=now() where id=?
        """, text(request.displayName(), 128, "模型显示名称"), modelCode, providerCode, providerName,
        providerModelId, protocol, baseUrl, encrypted, timeout, retries, status, actor, id);
    AiTagModelConfigView after = configById(id);
    audit(id, modelCode, actor, before, snapshot(after));
    syncLegacySingleton();
    return after;
  }

  @PatchMapping("/{id}")
  @Transactional
  public AiTagModelConfigView toggleConfig(@PathVariable UUID id, @RequestBody ToggleConfigRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null || request.enabled() == null) throw bad("必须填写启用状态");
    boolean analyzing = lockAnalysisSettings();
    String actor = actor(employeeNo);
    Map<String,Object> current = configRow(id);
    long version = ((Number) current.get("version")).longValue();
    if (request.expectedVersion() == null || request.expectedVersion() != version) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "标签分析模型配置已被其他管理员更新，请刷新后重试");
    }
    String before = snapshot(current);
    boolean active = "active".equals(current.get("status"));
    validateActiveModel(analyzing, active, request.enabled(), (String) current.get("protocol"));
    if (request.enabled()) baseUrl((String)current.get("base_url"), (String)current.get("protocol"));
    if (!active && request.enabled()) deactivateCurrent(actor);
    jdbc.update("update ai_tag_model_configs set status=?,version=version+1,updated_by=?,updated_at=now() where id=?",
        request.enabled() ? "active" : "disabled", actor, id);
    AiTagModelConfigView after = configById(id);
    audit(id, after.modelCode(), actor, before, snapshot(after));
    syncLegacySingleton();
    return after;
  }

  @DeleteMapping("/{id}")
  @Transactional
  public void deleteConfig(@PathVariable UUID id,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    lockAnalysisSettings();
    String actor = actor(employeeNo);
    Map<String,Object> current = configRow(id);
    if ("active".equals(current.get("status"))) throw bad("启用中的模型不能删除，请先停用");
    String modelCode = String.valueOf(current.get("model_code"));
    String before = snapshot(current);
    // The audit FK must resolve on insert. ON DELETE SET NULL preserves the history and model code.
    audit(id, modelCode, actor, before, "{\"deleted\":true,\"modelCode\":\"" + safeJson(modelCode) + "\"}");
    if (jdbc.update("delete from ai_tag_model_configs where id=?", id) != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "模型不存在");
    syncLegacySingleton();
  }

  // Always lock the singleton first so settings and model changes see the same active model.
  private boolean lockAnalysisSettings() {
    return Boolean.TRUE.equals(jdbc.queryForObject("select enabled from system_tag_analysis_settings where id=1 for update", Boolean.class));
  }

  private void validateActiveModel(boolean analyzing, boolean active, boolean enable, String protocol) {
    if (analyzing && ((active && !enable) || (enable && TagAnalysisProtocol.find(protocol).isEmpty()))) {
      throw new ResponseStatusException(HttpStatus.CONFLICT,
          "自动分析已开启，请先启用另一个兼容模型，或到系统设置关闭自动分析。");
    }
  }

  private void deactivateCurrent(String actor) {
    jdbc.update("update ai_tag_model_configs set status='disabled',version=version+1,updated_by=?,updated_at=now() where status='active'", actor);
  }

  /** Fixed synthetic input only. This does not enable the model or submit a generation job. */
  @PostMapping("/{id}/test")
  public ProbeResult testConfig(@PathVariable UUID id, @RequestBody ProbeRequest request) {
    if (request == null || request.expectedVersion() == null) throw bad("请刷新模型列表后重试");
    if (!probes.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有分析测试进行中，请稍后重试。");
    try {
      var model = jdbc.queryForMap("""
          select version,protocol,base_url,provider_model_id,encrypted_api_key,timeout_ms
          from ai_tag_model_configs where id=?
          """, id);
      if (!request.expectedVersion().equals(model.get("version")))
        throw new ResponseStatusException(HttpStatus.CONFLICT, "模型配置已更新，请刷新列表后重试。");
      var protocol = TagAnalysisProtocol.find((String)model.get("protocol"))
          .orElseThrow(() -> bad("该协议暂不支持测试分析。"));
      if (model.get("encrypted_api_key") == null) throw bad("请先保存完整的模型配置。");
      long start = System.nanoTime();
      var tags = new TagAnalysisClient(cipher).analyze(protocol, (String)model.get("base_url"), (String)model.get("provider_model_id"),
          (String)model.get("encrypted_api_key"), (int)model.get("timeout_ms"), SAMPLE).tags();
      return new ProbeResult(SAMPLE, tags, (System.nanoTime() - start) / 1_000_000);
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "标签分析模型不存在");
    } catch (TagAnalysisClient.Failure failure) {
      // Business validation failures must retain their safe explanation through gateway error pages.
      throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, failure.getMessage());
    } finally {
      probes.release();
    }
  }

  public record ProbeRequest(Long expectedVersion) {}
  public record ProbeResult(String sample, List<String> tags, long durationMs) {}

  void validateConfigRequest(AiTagModelConfigRequest request, boolean creating) {
    if (request == null) throw bad("缺少 AI 标签分析模型配置");
    text(request.displayName(), 128, "模型显示名称");
    identifier(request.modelCode(), "内部模型编码");
    identifier(request.providerCode(), "厂商编码");
    text(request.providerName(), 128, "厂商名称");
    text(request.providerModelId(), 128, "厂商模型名称");
    baseUrl(request.baseUrl(), protocol(request.protocol()));
    timeout(request.timeoutMs());
    retries(request.maxRetries());
    if (request.enabled() == null) throw bad("必须填写启用状态");
    if (creating && safeKey(request.apiKey()) == null) throw bad("新增模型必须填写 API Key");
  }

  void importConfiguration(AiTagModelConfigRequest request,String actor) {
    // Fresh installations have an unconfigured placeholder. Treat it as an empty slot only.
    var ids=jdbc.queryForList("""
        select id from ai_tag_model_configs where model_code=? and status='disabled'
          and coalesce(encrypted_api_key,'')='' for update
        """,UUID.class,request.modelCode());
    if(ids.isEmpty())createConfig(request,actor);
    else {
      var id=ids.getFirst();
      var old=configRow(id);
      updateConfig(id,new AiTagModelConfigRequest(request.displayName(),request.modelCode(),request.providerCode(),
          request.providerName(),request.providerModelId(),request.protocol(),request.baseUrl(),request.apiKey(),
          request.timeoutMs(),request.maxRetries(),request.enabled(),((Number)old.get("version")).longValue()),actor);
    }
  }

  private Map<String,Object> configRow(UUID id) {
    try {
      return jdbc.queryForMap("select * from ai_tag_model_configs where id=? for update", id);
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "标签分析模型不存在");
    }
  }

  private AiTagModelConfigView configById(UUID id) {
    try {
      return jdbc.queryForObject("""
          select id,display_name,model_code,provider_code,provider_name,provider_model_id,
                 protocol,base_url,encrypted_api_key,timeout_ms,max_retries,status,version,
                 updated_by,updated_at
          from ai_tag_model_configs where id=?
          """, (rs, row) -> configView(rs), id);
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "标签分析模型不存在");
    }
  }

  private AiTagModelConfigView configView(ResultSet rs) throws java.sql.SQLException {
    boolean keyConfigured = hasKey(rs.getString("encrypted_api_key"));
    boolean configured = !rs.getString("provider_code").isBlank()
        && !rs.getString("provider_name").isBlank()
        && !rs.getString("provider_model_id").isBlank()
        && !rs.getString("base_url").isBlank() && keyConfigured;
    return new AiTagModelConfigView(rs.getObject("id", UUID.class), rs.getString("display_name"),
        rs.getString("model_code"), rs.getString("provider_code"), rs.getString("provider_name"),
        rs.getString("provider_model_id"), rs.getString("protocol"), rs.getString("base_url"),
        keyConfigured, configured, rs.getInt("timeout_ms"), rs.getInt("max_retries"),
        rs.getString("status"), rs.getLong("version"), rs.getString("updated_by"),
        rs.getObject("updated_at").toString());
  }

  private String snapshot(AiTagModelConfigView value) {
    return "{\"id\":\"" + value.id() + "\",\"displayName\":\"" + safeJson(value.displayName())
        + "\",\"modelCode\":\"" + safeJson(value.modelCode()) + "\",\"providerCode\":\""
        + safeJson(value.providerCode()) + "\",\"providerModelId\":\"" + safeJson(value.providerModelId())
        + "\",\"protocol\":\"" + safeJson(value.protocol()) + "\",\"baseUrl\":\""
        + safeJson(value.baseUrl()) + "\",\"status\":\"" + value.status() + "\",\"keyConfigured\":"
        + value.keyConfigured() + ",\"timeoutMs\":" + value.timeoutMs() + ",\"maxRetries\":"
        + value.maxRetries() + "}";
  }

  private void audit(UUID id, String modelCode, String actor, String before, String after) {
    jdbc.update("""
        insert into ai_tag_model_configs_audits(id,model_id,model_code,changed_by,before_state,after_state)
        values(?,?,?,?,?::jsonb,?::jsonb)
        """, UUID.randomUUID(), id, modelCode, actor, before, after);
  }

  /** Keep the original singleton row current so an emergency rollback remains readable. */
  private void syncLegacySingleton() {
    var active = jdbc.queryForList("""
        select provider_code,provider_name,provider_model_id,protocol,base_url,encrypted_api_key,
               timeout_ms,max_retries,version,updated_by
        from ai_tag_model_configs where status='active' order by updated_at desc limit 1
        """);
    if (active.isEmpty()) {
      jdbc.update("""
          update ai_tag_model_config set provider_code='',provider_name='',provider_model_id='',
            protocol='openai_chat',base_url='',encrypted_api_key=null,timeout_ms=30000,max_retries=1,
            version=version+1,updated_by='multi-config-sync',updated_at=now() where id=1
          """);
      return;
    }
    Map<String,Object> row = active.getFirst();
    jdbc.update("""
        update ai_tag_model_config set provider_code=?,provider_name=?,provider_model_id=?,protocol=?,
          base_url=?,encrypted_api_key=?,timeout_ms=?,max_retries=?,version=version+1,
          updated_by=?,updated_at=now() where id=1
        """, row.get("provider_code"), row.get("provider_name"), row.get("provider_model_id"),
        row.get("protocol"), row.get("base_url"), row.get("encrypted_api_key"), row.get("timeout_ms"),
        row.get("max_retries"), "multi-config-sync");
  }

  private String actor(String employeeNo) { return employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo; }
  private String requiredKey(String value) {
    String normalized = safeKey(value);
    if (normalized == null) throw bad("新增模型必须填写 API Key");
    return normalized;
  }
  private String protocol(String value) {
    if (TagAnalysisProtocol.find(value).isEmpty() && !"custom".equals(value)) throw bad("协议类型无效");
    return value;
  }
  private int timeout(Integer value) {
    if (value == null || value < 1000 || value > 300000) throw bad("超时超出允许范围");
    return value;
  }
  private int retries(Integer value) {
    if (value == null || value < 0 || value > 5) throw bad("失败重试次数超出允许范围");
    return value;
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
        + "\",\"keyConfigured\":" + hasKey((String) row.get("encrypted_api_key"))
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
  private String baseUrl(String value, String protocol) {
    String normalized = value == null ? "" : value.trim();
    try {
      URI uri = URI.create(normalized);
      if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
          || uri.getPort() == 0 || uri.getPort() > 65535
          || normalized.length() > 2048 || normalized.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
    } catch (RuntimeException invalid) { throw bad("API 地址必须是有效的 HTTP 或 HTTPS 地址，且不能包含账号、查询参数或片段"); }
    try {
      TagAnalysisProtocol.find(protocol).ifPresent(selected -> selected.endpoint(normalized));
    } catch (IllegalArgumentException mismatch) {
      throw bad("API 地址与所选协议不匹配，请填写基础地址或对应的完整接口地址。");
    }
    return normalized.replaceAll("/+$", "");
  }
  // The list and legacy API both read the ciphertext from a locked row.
  private String updatedKey(Map<String,Object> current, String providerCode, String protocol,
      String baseUrl, String input) {
    String replacement = safeKey(input);
    if (replacement != null) return encrypt(replacement);

    String saved = (String) current.get("encrypted_api_key");
    if (!hasKey(saved)) throw bad("请填写 API Key");
    String previous = (String) current.get("protocol");
    boolean compatible = protocol.equals(previous)
        || ("openai_chat".equals(previous) && "openai_responses".equals(protocol))
        || ("openai_responses".equals(previous) && "openai_chat".equals(protocol));
    String savedUrl = (String) current.get("base_url");
    if (!providerCode.equalsIgnoreCase((String) current.get("provider_code"))
        || savedUrl == null || !baseUrl.equals(savedUrl.trim().replaceAll("/+$", ""))
        || !compatible) {
      throw bad("变更厂商编码、API 地址或切换自定义协议后，请重新填写 API Key");
    }
    return saved;
  }

  private boolean hasKey(String value) { return value != null && !value.isBlank(); }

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
  public record AiTagModelConfigRequest(String displayName, String modelCode, String providerCode,
      String providerName, String providerModelId, String protocol, String baseUrl, String apiKey,
      Integer timeoutMs, Integer maxRetries, Boolean enabled, Long expectedVersion) {
    @Override public String toString() {return "AI tag model [protected]";}
  }
  public record ToggleConfigRequest(Boolean enabled, Long expectedVersion) {}
  public record AiTagModelConfigView(UUID id, String displayName, String modelCode, String providerCode,
      String providerName, String providerModelId, String protocol, String baseUrl, boolean keyConfigured,
      boolean configured, int timeoutMs, int maxRetries, String status, long version, String updatedBy,
      String updatedAt) {}
}
