package com.dreamspace.admin.settings;

import com.dreamspace.shared.tags.TagAnalysisProtocol;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/system-settings/tag-analysis")
public class TagAnalysisSettingsAdminController {
  @Order(0)
  @RestControllerAdvice(assignableTypes = TagAnalysisSettingsAdminController.class)
  public static class Errors extends SystemSettingsErrorHandler {}

  private final JdbcTemplate jdbc;

  public TagAnalysisSettingsAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @GetMapping
  public TagAnalysisSettingsView get() {
    Map<String,Object> row = jdbc.queryForMap("""
        select s.enabled,s.version,s.updated_by,s.updated_at,m.protocol,m.base_url,
          exists(select 1 from ai_tag_model_configs) has_models,
          coalesce((m.provider_code<>'' and m.provider_name<>'' and m.provider_model_id<>''
            and m.base_url<>'' and m.encrypted_api_key<>'' and m.status='active'), false) model_configured
        from system_tag_analysis_settings s
        left join ai_tag_model_configs m on m.status='active'
        where s.id=1
        """);
    boolean configured = Boolean.TRUE.equals(row.get("model_configured"));
    boolean enabled = Boolean.TRUE.equals(row.get("enabled"));
    var protocol = TagAnalysisProtocol.find((String)row.get("protocol"));
    boolean available = configured && protocol.isPresent();
    if (available) {
      // A pre-V57 configuration may have a complete URL for a different protocol.
      try { protocol.orElseThrow().endpoint((String)row.get("base_url")); }
      catch (IllegalArgumentException invalid) { available = false; }
    }
    String reason;
    if (!configured) reason = Boolean.TRUE.equals(row.get("has_models"))
        ? "请先完善并启用一个标签分析模型。" : "请先添加标签分析模型。";
    else if (protocol.isEmpty()) reason = "当前协议暂不支持自动分析，请启用 Chat Completions 或 Responses API 模型。";
    else if (!available) reason = "请在模型配置中核对 API 地址与所选协议。";
    else reason = enabled ? "新作品通过审核后自动分析，私密作品除外。" : "已启用标签分析模型，可以开启自动分析。";
    return new TagAnalysisSettingsView(enabled, available, configured, reason,
        ((Number)row.get("version")).longValue(), row.get("updated_by") == null ? "" : String.valueOf(row.get("updated_by")),
        String.valueOf(row.get("updated_at")));
  }

  @PutMapping
  @Transactional
  public TagAnalysisSettingsView save(@RequestBody TagAnalysisSettingsRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null || request.expectedVersion() == null || request.expectedVersion() < 1 || request.enabled() == null)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "配置请求无效，请刷新后重试");
    Map<String,Object> current = jdbc.queryForMap("select enabled,version,updated_by from system_tag_analysis_settings where id=1 for update");
    long version = ((Number)current.get("version")).longValue();
    if (request.expectedVersion() != version) throw new ResponseStatusException(HttpStatus.CONFLICT, "系统设置已被其他管理员更新，请刷新后重试");
    TagAnalysisSettingsView settings = get();
    if (request.enabled() && !settings.available())
      throw new ResponseStatusException(HttpStatus.CONFLICT, settings.reason());
    if (request.enabled() == settings.enabled()) return settings;
    String actor = employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo;
    String before = "{\"enabled\":" + Boolean.TRUE.equals(current.get("enabled")) + "}";
    String after = "{\"enabled\":" + request.enabled() + "}";
    jdbc.update("update system_tag_analysis_settings set enabled=?,version=version+1,updated_by=?,updated_at=clock_timestamp() where id=1",
        request.enabled(), actor);
    jdbc.update("insert into system_tag_analysis_setting_audits(id,changed_by,before_state,after_state) values(?,?,?::jsonb,?::jsonb)",
        UUID.randomUUID(), actor, before, after);
    if (!request.enabled()) {
      jdbc.update("""
          update generation_tag_analyses set status='skipped', claim_token=null, failure_code='DISABLED', updated_at=now()
          where status in ('pending','running') and settings_version=?
          """, version);
    }
    return get();
  }

  public record TagAnalysisSettingsRequest(Boolean enabled, Long expectedVersion) {}
  public record TagAnalysisSettingsView(boolean enabled, boolean available, boolean modelConfigured,
      String reason, long version, String updatedBy, String updatedAt) {}
}
