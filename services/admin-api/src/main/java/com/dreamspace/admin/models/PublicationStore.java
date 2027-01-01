package com.dreamspace.admin.models;

import com.dreamspace.shared.images.ImageCatalog;
import com.dreamspace.shared.images.ImageCatalog.Directory;
import com.dreamspace.shared.images.ImageAdapter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;
import static com.dreamspace.shared.images.ModelDraft.*;

/** Every mutation holds the singleton directory lock until the caller's transaction commits. */
final class PublicationStore {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json = new ObjectMapper();
  private final ImageCatalog catalog;
  PublicationStore(JdbcTemplate jdbc) {
    this.jdbc=jdbc;
    this.catalog=new ImageCatalog(jdbc,json);
  }
  record Change(UUID requestId,long expectedRevision,int expectedVersion,Integer draftVersion,
                String action,boolean makeDefault,UUID replacementId,String role) {}
  record Receipt(UUID id,int version,boolean enabled,long revision,UUID defaultId,int inFlight) {}
  record State(UUID id,UUID modelId,UUID draftId,int version,boolean enabled,String name) {}

  Directory lock() { return catalog.directory(true); }

  State state(String field, UUID value) {
    String match=switch(field) {
      case "model" -> "a.model_id=?";
      case "draft" -> "a.draft_id=?";
      case "id" -> "a.id=?";
      default -> throw new IllegalArgumentException();
    };
    return jdbc.query("""
        select a.id,a.model_id,a.draft_id,a.current_version,a.enabled,v.display_name from image_publications a
        join image_publication_versions v on v.publication_id=a.id and v.version=a.current_version
        where
        """+match+" and not exists (select from model_archives x where x.model_id=a.model_id)",(rs,i)->new State(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
          rs.getInt(4),rs.getBoolean(5),rs.getString(6)),value).stream().findFirst().orElse(null);
  }

  static ResponseStatusException conflict() {
    return new ResponseStatusException(HttpStatus.CONFLICT,"模型版本或启用状态已变化，请刷新并核对后重试");
  }
  static String digest(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
  private String encode(Object value) {
    try { return json.writeValueAsString(value); }
    catch(JsonProcessingException ex) { throw new IllegalStateException("Cannot encode publication state"); }
  }

  Receipt replay(UUID target,Change op,String actor) {
    if (op==null || op.requestId()==null || op.action()==null) throw bad("缺少操作标识或类型");
    return jdbc.query("""
        select request_digest,after_state::text from image_publication_audits where actor=? and request_id=?
        """,(rs,n)->{
      if (!digest(target+":"+op).equals(rs.getString(1))) throw conflict();
      try { return json.readValue(rs.getString(2),Receipt.class); }
      catch (JsonProcessingException ex) { throw new IllegalStateException("Invalid publication receipt"); }
    },actor,op.requestId()).stream().findFirst().orElse(null);
  }

  void check(Directory dir, Change op, State current) {
    if (dir.revision()!=op.expectedRevision() || op.expectedVersion()!=(current==null?0:current.version())) throw conflict();
  }

  void uniqueName(UUID id,String name) {
    if (jdbc.queryForObject("""
        select exists(select 1 from image_publications a join image_publication_versions v
          on v.publication_id=a.id and v.version=a.current_version
          where a.enabled and a.id<>? and lower(trim(v.display_name))=lower(trim(?)))
        """,Boolean.class,id,name)) throw bad("已启用列表存在同名模型，请先修改公开名称");
  }

  Receipt apply(Directory dir,State previous,UUID target,UUID id,Change op,String actor) {
    State current=state("id",id);
    if (current==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到已发布模型");
    boolean enable;
    boolean prefer=false;
    switch(op.action()) {
      case "publish" -> {enable=true;prefer=op.makeDefault();}
      case "enable" -> enable=true;
      case "disable","archive","import_disabled" -> enable=false;
      case "default" -> {
        if (!current.enabled()) throw conflict();
        enable=true;prefer=true;
      }
      case "revoke" -> {
        var role=ModelConfigurationValidation.role(op.role());
        // Revoke this logical endpoint across all still-addressable published versions.
        jdbc.update("""
            update provider_credentials set status='disabled' where id in
              (select credential_id from image_publication_nodes where publication_id=? and role=?)
            """,id,role);
        enable=false;
      }
      default -> throw bad("不支持的发布操作");
    }
    if (enable) {
      uniqueName(id,current.name());
      if (jdbc.queryForObject("""
          select count(*) from image_publication_nodes n join provider_credentials k on k.id=n.credential_id
          where n.publication_id=? and n.version=? and (k.status<>'active' or k.encrypted_secret='')
          """,Integer.class,id,current.version())!=0) throw bad("节点凭据已撤销，须重新配置并发布");
    }
    UUID next=dir.defaultId();
    if (enable && (prefer || next==null)) next=id;
    else if (!enable && id.equals(next)) {
      var others=jdbc.queryForList("select id from image_publications where enabled and id<>?",UUID.class,id);
      if (!others.isEmpty() && (op.replacementId()==null || !others.contains(op.replacementId())))
        throw bad("请指定另一个已启用模型作为默认");
      next=others.isEmpty()?null:op.replacementId();
    }
    jdbc.update("""
        update image_publications set enabled=?,sale_revision=sale_revision+case when enabled<>? then 1 else 0 end
        where id=?
        """,enable,enable,id);
    jdbc.update("update models set status=? where id=?",enable?"active":"disabled",current.modelId());
    jdbc.update("""
        update model_endpoints e set enabled=(? and exists (
          select 1 from image_publication_nodes n where n.publication_id=? and n.version=? and n.endpoint_id=e.id))
        where model_id=?
        """,enable,id,current.version(),current.modelId());
    jdbc.update("update image_catalog set default_id=?,revision=revision+1 where singleton",next);
    if ("archive".equals(op.action()))
      jdbc.update("insert into model_archives(model_id,actor,reason) values(?,?,'删除已发布的图片模型')",current.modelId(),actor);
    var receipt=new Receipt(id,current.version(),enable,dir.revision()+1,next,inFlight(id));
    Map<String,Object> before=new LinkedHashMap<>();
    before.put("defaultId",dir.defaultId());
    before.put("version",previous==null?null:previous.version());
    before.put("enabled",previous!=null && previous.enabled());
    before.put("role",op.role());
    jdbc.update("""
        insert into image_publication_audits(publication_id,actor,request_id,operation,request_digest,before_state,after_state)
        values(?,?,?,?,?,?::jsonb,?::jsonb)
        """,id,actor,op.requestId(),op.action(),digest(target+":"+op),encode(before),encode(receipt));
    return receipt;
  }

  int inFlight(UUID id) {
    return jdbc.queryForObject("""
        select count(*) from generation_tasks where image_publication_id=?
        and status in ('queued','running','reviewing','reconciliation_required')
        """,Integer.class,id);
  }

  private int publishVersion(State prev,UUID id,UUID model,UUID draft,Integer source,
                             String name,String adapter,int sort,String actor) {
    int version=prev==null?1:prev.version()+1;
    // apply() enforces name uniqueness only for enabled publications.
    if (prev==null) jdbc.update("""
        insert into image_publications(id,model_id,draft_id,current_version) values(?,?,?,1)
        """,id,model,draft);
    else jdbc.update("update image_publications set current_version=?,sale_revision=sale_revision+1 where id=?",version,id);
    if (jdbc.update("""
        insert into image_publication_versions(publication_id,version,draft_id,draft_version,display_name,
            adapter,provider_code,provider_model_id,reference_image,sort_order,published_by)
        select ?,?,?,?,?,?,p.code,m.provider_model_id,coalesce((m.capabilities->>'referenceImage')::boolean,false),?,?
        from models m join model_providers p on p.id=m.provider_id where m.id=? and p.status='active'
        """,id,version,draft,source,name,adapter,sort,actor,model)!=1) throw bad("当前渠道未启用");
    return version;
  }

  /** Keep the exact published nodes and credential IDs. Do not promote draft-only connection edits. */
  void upgrade(Directory dir, State prev, Document doc, String actor) {
    var cap=doc.preset().capability();
    int version=publishVersion(prev,prev.id(),prev.modelId(),doc.id(),doc.version(),
        prev.name(),cap.adapter(),doc.config().sortOrder(),actor);
    if(jdbc.update("""
        insert into image_publication_nodes(publication_id,version,endpoint_id,role,protocol,base_url,credential_id,timeout_ms,max_retries)
        select publication_id,?,endpoint_id,role,protocol,base_url,credential_id,timeout_ms,max_retries
        from image_publication_nodes where publication_id=? and version=?
        """,version,prev.id(),prev.version())<1) throw conflict();
    apply(dir,prev,doc.id(),prev.id(),new Change(UUID.randomUUID(),dir.revision(),prev.version(),doc.version(),
        "publish",false,null,null),actor);
  }

  UUID restoreLegacy(UUID model, ModelAdminController.ConfigurationRequest c, boolean preferred,String actor) {
    var dir=lock();
    UUID id=UUID.randomUUID();
    int version=publishVersion(null,id,model,null,null,c.displayName(),ImageAdapter.LEGACY,0,actor);
    snapshot(id,version,model,"openai_images");
    apply(dir,null,model,id,new Change(UUID.randomUUID(),dir.revision(),0,null,
        c.enabled()?"publish":"import_disabled",preferred,null,null),actor);
    return id;
  }

  private void snapshot(UUID id, int version, UUID model, String protocol) {
    jdbc.update("""
        insert into image_publication_nodes(publication_id,version,endpoint_id,role,protocol,base_url,credential_id,timeout_ms,max_retries)
        select ?,?,e.id,e.role,e.protocol,e.base_url,e.credential_id,e.timeout_ms,e.max_retries
        from model_endpoints e join models m on m.id=e.model_id
        join provider_credentials k on k.id=e.credential_id and k.provider_id=m.provider_id
        where e.model_id=? and e.enabled and k.status='active' and k.encrypted_secret<>'' and e.protocol=?
        """,id,version,model,protocol);
    if (!jdbc.queryForObject("""
        select count(*)=(select count(*) from model_endpoints where model_id=? and enabled)
            and count(*) filter(where role='primary')=1
        from image_publication_nodes where publication_id=? and version=?
        """,Boolean.class,model,id,version)) throw bad("请检查同款主备协议、主节点及有效凭据");
  }

  // Called only after DraftRules, price approval and adapter validation succeed.
  Receipt publish(Directory dir, State prev, Document doc, Change op, String actor,
                  com.dreamspace.shared.security.CredentialCipher cipher) {
    Config c=doc.config();
    UUID id=prev==null?UUID.randomUUID():prev.id();
    UUID model=prev==null?UUID.randomUUID():prev.modelId();
    UUID provider;
    boolean reference=c.modes().stream().anyMatch(m->m.id().equals("reference"));
    if (prev==null) {
      provider=jdbc.queryForObject("""
          insert into model_providers(code,name,protocol) values(?,?,?) returning id
          """,UUID.class,"published_"+id,c.provider(),c.protocol());
      jdbc.update("""
          insert into models(id,provider_id,code,display_name,provider_model_id,status)
          values(?,?,?,?,?,'disabled')
          """,model,provider,"image_"+id,c.name(),c.modelId());
    } else {
      provider=jdbc.queryForObject("select provider_id from models where id=?",UUID.class,model);
      jdbc.update("update model_providers set name=? where id=?",c.provider(),provider);
    }
    jdbc.update("update models set display_name=?,capabilities=jsonb_build_object('textToImage',?::boolean,'referenceImage',?::boolean) where id=?",
        c.name(),c.modes().stream().anyMatch(m->m.id().equals("text")),reference,model);
    ImageAdapter capability=Objects.requireNonNull(doc.preset().capability());
    installNode(doc.id(),model,provider,"primary",c.primary(),cipher,capability.protocol());
    if (c.backup()!=null) installNode(doc.id(),model,provider,"backup",c.backup(),cipher,capability.protocol());
    else jdbc.update("update model_endpoints set enabled=false where model_id=? and role='backup'",model);
    int version=publishVersion(prev,id,model,doc.id(),doc.version(),c.name(),capability.adapter(),c.sortOrder(),actor);
    snapshot(id,version,model,capability.protocol());
    return apply(dir,prev,doc.id(),id,op,actor);
  }

  private void installNode(UUID draft,UUID model,UUID provider,String role,Node node,
                           com.dreamspace.shared.security.CredentialCipher cipher,String protocol) {
    String envelope=jdbc.queryForObject("""
        select encrypted_secret from model_draft_credentials where draft_id=? and role=? for share
        """,String.class,draft,role);
    String fingerprint;
    try { fingerprint=digest(cipher.decrypt(envelope)); }
    catch(IllegalStateException failure) { throw bad("无法解密节点凭据，请核对部署密钥"); }
    if (jdbc.queryForObject("""
        select exists(select 1 from provider_credentials where provider_id=? and fingerprint=? and status='disabled')
        """,Boolean.class,provider,fingerprint)) throw bad("凭据已撤销，请先填写新的节点密钥");
    var credential=jdbc.queryForObject("""
        insert into provider_credentials(provider_id,encrypted_secret,fingerprint) values(?,?,?) returning id
        """,UUID.class,provider,envelope,fingerprint);
    jdbc.update("""
        insert into model_endpoints(model_id,credential_id,role,node_name,protocol,base_url,timeout_ms,max_retries,enabled)
        values(?,?,?,?,?,?,?,?,true)
        on conflict(model_id,role) do update set credential_id=excluded.credential_id,
          base_url=excluded.base_url,timeout_ms=excluded.timeout_ms,max_retries=excluded.max_retries,
          health_status='unknown',enabled=true
        """,model,credential,role,role,protocol,node.url(),node.timeoutMs(),node.maxRetries());
  }

  void guardLegacy(UUID model,boolean full) {
    if (jdbc.queryForObject("select exists(select from model_archives where model_id=?)",Boolean.class,model))
      throw bad("该模型已归档，请从预设库新建模型");
    var published=state("model",model);
    if (published!=null && (!full || published.draftId()!=null))
      throw bad("此模型已发布，请通过模型配置页的完整配置操作");
  }

  static final String LEGACY_DIFFERENCE = """
        (m.display_name<>v.display_name and v.published_by<>'upgrade-v60')
          or m.provider_model_id<>v.provider_model_id or p.code<>v.provider_code
          or coalesce((m.capabilities->>'referenceImage')::boolean,false)<>v.reference_image
          or exists(select 1 from model_endpoints e
            left join image_publication_nodes n on n.publication_id=v.publication_id and n.version=v.version and e.id=n.endpoint_id
            where e.model_id=m.id and (n.endpoint_id is null or (e.protocol,e.base_url,e.credential_id,e.timeout_ms,e.max_retries)
              is distinct from (n.protocol,n.base_url,n.credential_id,n.timeout_ms,n.max_retries)))
        """;

  private boolean unsavedLegacyChange(State current) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select "+LEGACY_DIFFERENCE+"""
        from models m join model_providers p on p.id=m.provider_id
        join image_publication_versions v on v.publication_id=? and v.version=? where m.id=?
        """,Boolean.class,current.id(),current.version(),current.modelId()));
  }

  void legacy(Directory dir,UUID model,boolean enabled,boolean replace,String employee) {
    legacy(dir,model,enabled,replace,employee,null);
  }

  void legacy(Directory dir,UUID model,boolean enabled,boolean replace,String employee,UUID requestId) {
    State old=state("model",model);
    if (old==null && !enabled) return;
    if (old!=null && old.draftId()!=null) throw bad("请通过预设草稿维护此模型");
    UUID id=old==null?UUID.randomUUID():old.id();
    String actor=employee==null || employee.isBlank()?"unknown":employee;
    Change change=new Change(requestId==null?UUID.randomUUID():requestId,dir.revision(),old==null?0:old.version(),null,
        enabled?"enable":"disable",false,null,null);
    if (enabled && old!=null && !replace && !old.enabled() && unsavedLegacyChange(old))
      throw bad("此配置有待发布修改，请打开完整配置核对后保存并发布，或在已发布列表恢复原版本");
    if (enabled && (replace || old==null)) {
      var row=jdbc.queryForMap("select provider_model_id,display_name from models where id=?",model);
      if (!"gpt-image-2".equals(row.get("provider_model_id"))) throw bad("该型号尚未接入，请保存为停用配置或从预设库选择");
      String name=(String)row.get("display_name");
      int version=publishVersion(old,id,model,null,null,name,"gpt_image_2",0,actor);
      snapshot(id,version,model,"openai_images");
      change=new Change(change.requestId(),dir.revision(),version,null,"publish",false,null,null);
    }
    apply(dir,old,id,id,change,actor);
  }
}
