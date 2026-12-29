package com.dreamspace.admin.settings;

import java.util.Map;
import java.util.UUID;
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

@RestController
@RequestMapping("/api/admin/system-settings/tag-analysis")
public class TagAnalysisSettingsAdminController {
  private final JdbcTemplate jdbc;

  public TagAnalysisSettingsAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @GetMapping
  public TagAnalysisSettingsView get() {
    Map<String,Object> row = jdbc.queryForMap("""
        select s.enabled,s.version,s.updated_by,s.updated_at,
          coalesce((m.provider_code<>'' and m.provider_name<>'' and m.provider_model_id<>''
            and m.base_url<>'' and m.encrypted_api_key is not null and m.status='active'), false) model_configured
        from system_tag_analysis_settings s
        left join ai_tag_model_configs m on m.status='active'
        where s.id=1
        """);
    boolean configured = Boolean.TRUE.equals(row.get("model_configured"));
    String reason = configured ? "AI 标签分析服务尚未接入，当前阶段保持关闭。"
        : "请先在模型配置中填写 AI 标签分析模型。AI 分析服务尚未接入，当前阶段保持关闭。";
    return new TagAnalysisSettingsView(Boolean.TRUE.equals(row.get("enabled")), false, configured, reason,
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
    if (request.enabled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "AI 标签分析服务尚未接入，暂不能开启");
    String actor = employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo;
    String before = "{\"enabled\":" + Boolean.TRUE.equals(current.get("enabled")) + "}";
    jdbc.update("update system_tag_analysis_settings set enabled=false,version=version+1,updated_by=?,updated_at=now() where id=1", actor);
    jdbc.update("insert into system_tag_analysis_setting_audits(id,changed_by,before_state,after_state) values(?,?,?::jsonb,'{\"enabled\":false}'::jsonb)", UUID.randomUUID(), actor, before);
    return get();
  }

  public record TagAnalysisSettingsRequest(Boolean enabled, Long expectedVersion) {}
  public record TagAnalysisSettingsView(boolean enabled, boolean available, boolean modelConfigured,
      String reason, long version, String updatedBy, String updatedAt) {}
}
