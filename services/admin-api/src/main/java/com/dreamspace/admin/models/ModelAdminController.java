package com.dreamspace.admin.models;

import com.dreamspace.shared.images.ImageApi;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
  private final PublicationStore publications;
  private static final ObjectMapper JSON = new ObjectMapper();

  public ModelAdminController(JdbcTemplate jdbc, String secret) {
    this(jdbc, secret, "");
  }

  @Autowired
  public ModelAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String secret,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc = jdbc;
    this.cipher = new CredentialCipher(secret, previousKeys);
    this.publications = new PublicationStore(jdbc);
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
    var drafts = jdbc.query("select id,encrypted_secret from model_draft_credentials order by id for update",
        (rs, rowNum) -> new StoredCredential(rs.getObject("id", UUID.class), rs.getString("encrypted_secret")));
    var videoNodes = jdbc.query("select id,encrypted_secret from video_publication_nodes order by id for update",
        (rs,row) -> new StoredCredential(rs.getObject(1,UUID.class),rs.getString(2)));
    var locators = jdbc.query("select task_id,result_secret from video_jobs where result_secret is not null order by task_id for update",
        (rs,row) -> new StoredCredential(rs.getObject(1,UUID.class),rs.getString(2)));
    var replacements = new java.util.ArrayList<StoredCredential>(stored.size());
    var draftReplacements = new java.util.ArrayList<StoredCredential>(drafts.size());
    try {
      videoNodes = rewrapped(videoNodes);
      locators = rewrapped(locators);
      // Prepare every replacement first. A single undecryptable record aborts before the first write.
      for (StoredCredential credential : stored) {
        replacements.add(new StoredCredential(credential.id(), cipher.reencrypt(credential.encryptedSecret())));
      }
      for (StoredCredential credential : drafts) {
        draftReplacements.add(new StoredCredential(credential.id(), cipher.reencrypt(credential.encryptedSecret())));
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
    if (!draftReplacements.isEmpty()) jdbc.batchUpdate(
        "update model_draft_credentials set encrypted_secret=? where id=?",
        draftReplacements, 250, (ps, credential) -> {
          ps.setString(1, credential.encryptedSecret());
          ps.setObject(2, credential.id());
        });
    if (!videoNodes.isEmpty()) jdbc.batchUpdate("update video_publication_nodes set encrypted_secret=? where id=?",
        videoNodes,250,(ps,r)->{ps.setString(1,r.encryptedSecret());ps.setObject(2,r.id());});
    if (!locators.isEmpty()) jdbc.batchUpdate("update video_jobs set result_secret=? where task_id=?",
        locators,250,(ps,r)->{ps.setString(1,r.encryptedSecret());ps.setObject(2,r.id());});
    int updatedCount = replacements.size() + draftReplacements.size() + videoNodes.size() + locators.size();
    jdbc.update("insert into credential_rotation_audits(employee_no,updated_count) values(?,?)",
        employeeNo == null || employeeNo.isBlank() ? "unknown" : employeeNo, updatedCount);
    return Map.of("updatedCount", updatedCount);
  }

  private java.util.List<StoredCredential> rewrapped(java.util.List<StoredCredential> stored) {
    return stored.stream().map(row -> new StoredCredential(row.id(),cipher.reencrypt(row.encryptedSecret()))).toList();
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
        where not exists(select 1 from image_publications a where a.model_id=m.id and a.draft_id is not null)
          and not exists(select from model_archives x where x.model_id=m.id)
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
    if (ImageApi.same(request.primary().baseUrl(),request.backup().baseUrl())) throw bad("主备地址不能相同");
    var directory = publications.lock();
    ConfigurationMutation mutation=request.mutation();
    String actor=employeeNo==null || employeeNo.isBlank()?"unknown":employeeNo;
    String digest=null;
    if (mutation!=null) {
      if (mutation.requestId()==null || mutation.expectedRevision()<1 || mutation.expectedVersion()<0)
        throw bad("缺少配置操作标识或版本");
      digest=PublicationStore.digest(normalizedCode+":"+json(request));
      var prior=jdbc.queryForList("""
          select request_digest,mutation_receipt::text receipt from model_configuration_audits
          where changed_by=? and request_id=?
          """,actor,mutation.requestId());
      if (!prior.isEmpty()) {
        if (!digest.equals(prior.getFirst().get("request_digest"))) throw PublicationStore.conflict();
        try { return JSON.readTree((String)prior.getFirst().get("receipt")); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid configuration receipt"); }
      }
      if (directory.revision()!=mutation.expectedRevision()) throw PublicationStore.conflict();
    }
    var owned = jdbc.queryForList("select id from models where code=?",UUID.class,normalizedCode);
    UUID modelBefore = owned.isEmpty()?null:owned.getFirst();
    var publication=modelBefore==null?null:publications.state("model",modelBefore);
    if (mutation!=null && mutation.expectedVersion()!=(publication==null?0:publication.version()))
      throw PublicationStore.conflict();
    if (mutation!=null && publication!=null && publication.enabled() && !request.enabled())
      throw bad("请通过已发布模型列表启停或指定默认接替模型");
    if (modelBefore!=null) publications.guardLegacy(modelBefore,true);
    saveProvider(request.provider(),modelBefore);
    String beforeState = configurationSnapshot(normalizedCode);
    if (!normalizedCode.equals(targetCode)) {
      UUID existing = findId("select id from models where code=? for update", normalizedCode, "模型不存在");
      if (jdbc.queryForObject("select count(*) from models where code=?", Long.class, targetCode) > 0) {
        throw bad("内部模型编码已存在");
      }
      jdbc.update("update models set code=? where id=?", targetCode, existing);
    }
    Map<String, Object> saved = saveModel(new ModelRequest(request.provider().code(), targetCode,
        request.displayName(), request.providerModelId()));
    UUID modelId = (UUID) saved.get("id");
    jdbc.update("update models set capabilities=?::jsonb,status=? where id=?",
        "{\"textToImage\":true,\"referenceImage\":" + request.referenceImage() + "}",
        request.enabled() ? "active" : "disabled", modelId);
    saveNode(targetCode, "primary", request.primary(), request.enabled());
    saveNode(targetCode, "backup", request.backup(), request.enabled());
    if (mutation!=null && !request.enabled())
      jdbc.update("update image_catalog set revision=revision+1 where singleton");
    else publications.legacy(directory,modelId,request.enabled(),true,employeeNo,mutation==null?null:mutation.requestId());
    var receipt=Map.of("id",modelId,"code",targetCode);
    String afterState=configurationSnapshot(targetCode);
    if (mutation==null) recordConfigurationAudit(targetCode,employeeNo,beforeState,afterState);
    else jdbc.update("""
        insert into model_configuration_audits(model_code,changed_by,before_state,after_state,request_id,request_digest,mutation_receipt)
        values(?,?,?::jsonb,?::jsonb,?,?,?::jsonb)
        """,targetCode,actor,beforeState,afterState,mutation.requestId(),digest,json(receipt));
    return receipt;
  }

  private static String json(Object value) {
    try { return JSON.writeValueAsString(value); }
    catch (JsonProcessingException ex) { throw new IllegalStateException("Cannot encode model configuration operation"); }
  }

  @PostMapping("/providers")
  @Transactional
  public Map<String, Object> provider(@RequestBody ProviderRequest request) {
    publications.lock();
    return saveProvider(request,null);
  }
  private Map<String,Object> saveProvider(ProviderRequest request,UUID editing) {
    if (request == null) throw bad("缺少厂商配置");
    String providerCode = code(request.code(), "厂商编码");
    if (Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from model_providers p join models m on m.provider_id=p.id
          where p.code=? and m.id is distinct from ? and (p.name<>? or p.protocol<>?
            or exists (select 1 from image_publications a where a.model_id=m.id and a.draft_id is not null)))
        """,Boolean.class,providerCode,editing,request.name(),request.protocol())))
      throw bad("该厂商已被其他配置引用，请使用独立的厂商编码");
    UUID id = jdbc.queryForObject("""
        insert into model_providers(code,name,protocol) values(?,?,?)
        on conflict(code) do update set name=excluded.name,protocol=excluded.protocol returning id
        """, UUID.class, providerCode, text(request.name(), 128, "厂商名称"), protocol(request.protocol()));
    return Map.of("id", id, "code", providerCode);
  }

  @PostMapping("/models")
  @Transactional
  public Map<String, Object> model(@RequestBody ModelRequest request) {
    publications.lock();
    if (request!=null) {
      var targets=jdbc.queryForList("select id from models where code=?",UUID.class,code(request.code(),"内部模型编码"));
      if (!targets.isEmpty()) publications.guardLegacy(targets.getFirst(),false);
      if (Boolean.TRUE.equals(jdbc.queryForObject("""
          select exists(select 1 from model_providers p join models m on m.provider_id=p.id
          join image_publications a on a.model_id=m.id where p.code=? and a.draft_id is not null)
          """,Boolean.class,code(request.providerCode(),"厂商编码")))) throw bad("不可引用发布模型的专属渠道");
    }
    return saveModel(request);
  }

  private Map<String,Object> saveModel(ModelRequest request) {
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
    publications.lock();
    return saveEndpoint(request, null);
  }

  /** Only invoked for new configurations after the whole workbook passed preview validation. */
  UUID restore(TransferData.Legacy row,String actor) {
    var c=row.config();
    boolean live="发布".equals(row.stage());
    var current=jdbc.queryForList("select id from models where code=?",UUID.class,c.code());
    saveProvider(c.provider(),current.isEmpty()?null:current.getFirst());
    UUID model=(UUID)saveModel(new ModelRequest(c.provider().code(),c.code(),c.displayName(),c.providerModelId())).get("id");
    jdbc.update("""
        update models set capabilities=jsonb_build_object('textToImage',true,'referenceImage',?::boolean),
          status=? where id=?
        """,c.referenceImage(),c.enabled()?"active":"disabled",model);
    saveNode(c.code(),"primary",c.primary(),live);
    if(c.backup()!=null)saveNode(c.code(),"backup",c.backup(),live);
    if(live)return publications.restoreLegacy(model,c,row.preferred(),actor);
    jdbc.update("update image_catalog set revision=revision+1 where singleton");
    return null;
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
    if (enabled==null) publications.guardLegacy(modelId,false);
    UUID providerId = findId("select provider_id from models where id=?", modelId, "模型不存在");
    var existing = jdbc.queryForList("""
        select e.credential_id,e.base_url,e.protocol,c.provider_id,c.status credential_status
        from model_endpoints e left join provider_credentials c on c.id=e.credential_id
        where e.model_id=? and e.role=?
        """, modelId, nodeRole);
    UUID credential = null;
    if (key != null) {
      String fingerprint=sha(key);
      if (Boolean.TRUE.equals(jdbc.queryForObject("""
          select exists(select 1 from provider_credentials k join image_publication_nodes n on n.credential_id=k.id
            where k.status='disabled' and k.fingerprint=? and (k.provider_id=? or n.endpoint_id in (
              select id from model_endpoints where model_id=? and role=?)))
          """,Boolean.class,fingerprint,providerId,modelId,nodeRole)))
        throw bad("凭据已撤销，请填写新的节点密钥");
      String encrypted;
      try { encrypted = cipher.encrypt(key); }
      catch (IllegalStateException unavailable) {
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "凭据加密未就绪，请配置服务端部署密钥后重试");
      }
      credential = jdbc.queryForObject("""
          insert into provider_credentials(provider_id,encrypted_secret,fingerprint) values(?,?,?) returning id
          """, UUID.class, providerId, encrypted, fingerprint);
    } else if (!existing.isEmpty()) {
      var previous = existing.getFirst();
      // Retaining a key must never silently send it to a newly edited host/provider/protocol.
      if (!ImageApi.same(url,(String)previous.get("base_url")) || !node.protocol().equals(previous.get("protocol"))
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

  @DeleteMapping("/{id}")
  @Transactional
  public void deleteModel(@PathVariable UUID id) {
    publications.lock();
    publications.guardLegacy(id,false);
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

  @Transactional
  public void toggleModel(UUID id, ToggleRequest request) { toggleModel(id, request, null); }

  @PatchMapping("/{id}")
  @Transactional
  public void toggleModel(@PathVariable UUID id, @RequestBody ToggleRequest request,
      @RequestAttribute(name="dreamspace.admin.employeeNo", required=false) String employeeNo) {
    if (request == null || request.enabled() == null) throw bad("必须填写启用状态");
    var directory=publications.lock();
    publications.guardLegacy(id,true);
    String modelCode = jdbc.query("select code from models where id=?", rs -> rs.next() ? rs.getString(1) : null, id);
    String beforeState = modelCode == null ? null : configurationSnapshot(modelCode);
    if (modelCode==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"模型不存在");
    if (publications.state("model",id)==null) {
      jdbc.update("update models set status=? where id=?",request.enabled()?"active":"disabled",id);
      jdbc.update("update model_endpoints set enabled=? where model_id=?",request.enabled(),id);
    }
    publications.legacy(directory,id,request.enabled(),false,employeeNo);
    recordConfigurationAudit(modelCode, employeeNo, beforeState, configurationSnapshot(modelCode));
  }

  @PatchMapping("/endpoints/{id}")
  @Transactional
  public void toggle(@PathVariable UUID id, @RequestBody ToggleRequest request) {
    if (request == null || request.enabled() == null) throw bad("必须填写启用状态");
    publications.lock();
    var owners=jdbc.queryForList("select model_id from model_endpoints where id=?",UUID.class,id);
    if (!owners.isEmpty()) publications.guardLegacy(owners.getFirst(),false);
    if (jdbc.update("update model_endpoints set enabled=? where id=?", request.enabled(), id) != 1) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在");
    }
  }

  private UUID findId(String sql, Object argument, String message) {
    try { return jdbc.queryForObject(sql, UUID.class, argument); }
    catch (EmptyResultDataAccessException missing) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, message); }
  }

  static void validateNode(NodeRequest node) {
    text(node.nodeName(), 128, "节点名称"); protocol(node.protocol()); baseUrl(node.baseUrl());
    try { ImageApi.base(node.baseUrl()); }
    catch (IllegalArgumentException invalid) { throw bad("请填写图片 API 基础地址，无需 /v1，勿包含完整接口路径或重复版本号"); }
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
      Boolean referenceImage, Boolean enabled, NodeRequest primary, NodeRequest backup,ConfigurationMutation mutation) {
    public ConfigurationRequest(String code,ProviderRequest provider,String displayName,String providerModelId,
        Boolean referenceImage,Boolean enabled,NodeRequest primary,NodeRequest backup) {
      this(code,provider,displayName,providerModelId,referenceImage,enabled,primary,backup,null);
    }
    public ConfigurationRequest(ProviderRequest provider, String displayName, String providerModelId,
        Boolean referenceImage, Boolean enabled, NodeRequest primary, NodeRequest backup) {
      this(null, provider, displayName, providerModelId, referenceImage, enabled, primary, backup);
    }
  }
  public record ConfigurationMutation(UUID requestId,long expectedRevision,int expectedVersion) {}
  public record ToggleRequest(Boolean enabled) {}
}
