package com.dreamspace.admin.models;

import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.video.VideoCatalog;
import com.dreamspace.shared.video.VideoCatalog.Offer;
import com.dreamspace.admin.models.PublicationStore.Change;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;
import static com.dreamspace.admin.models.PublicationStore.*;
import static com.dreamspace.shared.images.ModelDraft.*;
import static com.dreamspace.admin.models.ImagePublicationController.*;

@RestController
@RequestMapping("/api/admin/models/video")
public class VideoPublicationController {
  @RestControllerAdvice(assignableTypes=VideoPublicationController.class)
  @Order(Ordered.HIGHEST_PRECEDENCE)
  static class Errors extends ModelAdminErrorHandler {}
  private static final String RIGHTS="dreamspace.admin.permissions";
  private static final String ACTOR="dreamspace.admin.employeeNo";
  private final JdbcTemplate jdbc;
  private final VideoCatalog catalog;
  private final DraftStore drafts;
  private final CredentialCipher cipher;
  private final ObjectMapper json;

  public VideoPublicationController(JdbcTemplate jdbc,ObjectMapper json,DraftStore drafts,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc=jdbc;
    this.json=json;
    this.drafts=drafts;
    catalog=new VideoCatalog(jdbc,json);
    cipher=new CredentialCipher(activeKey,previousKeys);
  }

  record VideoDirectory(long revision, UUID defaultId, List<Entry> items, boolean mediaReady) {}

  @GetMapping("/publications")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public VideoDirectory list(@RequestAttribute(RIGHTS) Set<String> rights) {
    var dir=catalog.directory(false);
    boolean ready=catalog.ready();
    boolean prices=rights.contains("system_settings.read");
    var now=Instant.now();
    return new VideoDirectory(dir.revision(),dir.defaultId(),catalog.list().stream().map(o->{
      var c=o.config();
      boolean image=c.modes().stream().anyMatch(v->!v.inputs().isEmpty());
      return new Entry(o.id(),o.id(),o.draftId(),o.draftVersion(),o.head(),c.name(),o.version(),o.enabled(),
          ready && o.enabled() && o.routable(),image,o.backup(),o.draftVersion()!=o.head(),o.inFlight(),"independent",
          prices?o.minimum(now):null,c.fields().get("resolution"),c.modes().stream().map(Choice::id).toList(),image?1:0,o.materials());
    }).toList(),ready);
  }

  @GetMapping("/publications/history")
  public List<Map<String,Object>> history() {
    return jdbc.queryForList("""
        select h.actor,h.operation,h.created_at,h.publication_id,d.configuration->>'name' display_name,
               nullif(h.previous_version,0)::text previous_version,h.after_state->>'version' as version,
               h.before_default,h.after_state->>'defaultId' as after_default,h.role
        from video_publication_audits h join video_publication_versions v
          on v.publication_id=h.publication_id and v.version=(h.after_state->>'version')::integer
        join model_draft_versions d on (d.draft_id,d.version)=(v.draft_id,v.draft_version)
        order by h.created_at desc,h.request_id desc limit 100
        """);
  }

  private List<String> issues(Document doc,boolean approved,boolean prices) {
    var profile=doc.preset().videoCapability();
    if(profile==null) return List.of("未适配提交、查单及转存，仅支持试算");
    var issues=new ArrayList<>(DraftRules.validate(doc.preset(),doc.config(),doc.keys()));
    issues.addAll(profile.adjustments(doc.config()));
    if (!doc.pricing().dimensions().containsAll(List.of("mode","resolution","duration")))
      issues.add("请按模式、清晰度和时长分别签价");
    var matrix=DraftPricing.validate(doc.preset(),doc.config(),doc.pricing());
    if (matrix.missing()>0 || !approved)
      issues.add(prices && matrix.missing()>0?matrix.missing()+" 个规格待定价":"请由定价管理员确认价格表");
    if(!catalog.ready()) issues.add("暂无就绪的视频工作节点，请检查媒体工具和临时空间");
    return issues;
  }

  @GetMapping("/drafts/{id}/readiness")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Readiness readiness(@PathVariable UUID id,@RequestAttribute(RIGHTS) Set<String> rights) {
    var dir=catalog.directory(false);
    var doc=drafts.get(id,false,true);
    var current=byDraft(id);
    var profile=doc.preset().videoCapability();
    boolean prices=rights.contains("system_settings.read");
    boolean approved=drafts.approved(doc);
    var changes=new ArrayList<String>();
    if(current==null) changes.add("首次发布视频模型");
    else changes.addAll(DraftStore.visible(DraftRules.changes(drafts.version(id,current.draftVersion()),
        doc.config(),doc.pricing(),false,false),prices));
    if(dir.defaultId()==null) changes.add("首款视频将设为默认，不影响默认图片");
    var missing=issues(doc,approved,prices);
    List<PriceDifference> differences=prices?ImagePublicationController.priceDifferences(
        current==null?null:current.prices(),doc.pricing()):List.of();
    return new Readiness(dir.revision(),dir.defaultId(),current==null?0:current.version(),doc.version(),approved,
        missing,changes,profile==null?null:profile.submitPath()+" · "+profile.queryPath(),differences,
        prices && missing.isEmpty()?VideoCatalog.minimumTotal(doc.pricing(),Instant.now()):null);
  }

  private Offer byDraft(UUID id) {
    var ids=jdbc.queryForList("select id from video_publications where draft_id=?",UUID.class,id);
    return ids.isEmpty()?null:catalog.find(ids.getFirst(),false).orElseThrow(PublicationStore::conflict);
  }

  private void writer(Set<String> rights,Change op) {
    if (!rights.containsAll(Set.of("models.read","models.write"))
        || "revoke".equals(op.action()) && !rights.contains("models.credentials.rotate"))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有执行此操作的权限");
    if(op.requestId()==null || op.action()==null) throw bad("缺少操作标识");
  }

  private Receipt replay(UUID target,Change op,String actor) {
    return jdbc.query("select request_digest,after_state::text from video_publication_audits where actor=? and request_id=?",
        (r,n)->{
          if(!digest(target+":"+op).equals(r.getString(1))) throw conflict();
          try { return json.readValue(r.getString(2),Receipt.class); }
          catch(java.io.IOException e) { throw new IllegalStateException("Invalid video publication receipt"); }
        },actor,op.requestId()).stream().findFirst().orElse(null);
  }

  @PostMapping("/drafts/{draft}/publish")
  @Transactional
  public Receipt publish(@PathVariable UUID draft,@RequestBody Change op,@RequestAttribute(ACTOR) String actor,
                         @RequestAttribute(RIGHTS) Set<String> rights) {
    writer(rights,op);
    if (!"publish".equals(op.action()) || op.draftVersion()==null || op.replacementId()!=null || op.role()!=null)
      throw bad("请选择要发布的视频草稿");
    var dir=catalog.directory(true);
    var previous=replay(draft,op,actor);
    if (previous!=null) return previous;
    var current=byDraft(draft);
    var doc=drafts.get(draft,true,true);
    if (dir.revision()!=op.expectedRevision() || op.expectedVersion()!=(current==null?0:current.version())
        || doc.version()!=op.draftVersion()) throw conflict();
    if(current!=null && current.draftVersion()==doc.version()) throw bad("本版已经发布，请在已发布列表操作");
    if (dir.defaultId()==null && !op.makeDefault()) throw bad("请确认将首款视频设为默认模型");
    var missing=issues(doc,drafts.approved(doc),rights.contains("system_settings.read"));
    if(!missing.isEmpty()) throw bad(String.join("；",missing));

    return install(draft,op,actor,dir,current,doc);
  }

  /** Restoring a catalog never dispatches work. User admission still requires a live worker. */
  UUID restore(Document doc,boolean enabled,boolean preferred,String actor) {
    var dir=catalog.directory(true);
    var change=new Change(UUID.randomUUID(),dir.revision(),0,doc.version(),
        enabled?"import_enabled":"import_disabled",preferred,null,null);
    return install(doc.id(),change,actor,dir,null,doc).id();
  }

  private Receipt install(UUID draft,Change op,String actor,VideoCatalog.Directory dir,Offer current,Document doc) {
    int version=op.expectedVersion()+1;
    UUID id=current==null?UUID.randomUUID():current.id();
    if(current==null)
      jdbc.update("insert into video_publications(id,draft_id,current_version,enabled) values(?,?,?,false)",id,draft,version);
    else jdbc.update("update video_publications set current_version=? where id=?",version,id);
    jdbc.update("""
        insert into video_publication_versions(publication_id,version,draft_id,draft_version,protocol,published_by)
        values(?,?,?,?,?,?)
        """,id,version,draft,doc.version(),doc.config().protocol(),actor);
    snapshot(draft,id,version,"primary",doc.config().primary());
    if(doc.config().backup()!=null) snapshot(draft,id,version,"backup",doc.config().backup());
    return apply(dir,draft,id,op,actor);
  }

  private void snapshot(UUID draft,UUID id,int version,String role,Node node) {
    String secret=jdbc.queryForObject("select encrypted_secret from model_draft_credentials where draft_id=? and role=?",
        String.class,draft,role);
    try {
      String material=cipher.decrypt(secret);
      if (jdbc.queryForList("""
          select encrypted_secret from video_publication_nodes where publication_id=? and revoked_at is not null
          """,String.class,id).stream().anyMatch(old->cipher.decrypt(old).equals(material)))
        throw bad("此节点密钥已被紧急撤销，请更换密钥并保存后重新发布");
      secret=cipher.encrypt(material);
    } catch(IllegalStateException invalid) {
      throw bad("无法读取节点密钥，请先核对加密配置");
    }
    jdbc.update("""
        insert into video_publication_nodes(publication_id,version,role,base_url,timeout_ms,encrypted_secret)
        values(?,?,?,?,?,?)
        """,id,version,role,node.url(),node.timeoutMs(),secret);
  }

  @PatchMapping("/publications/{id}")
  @Transactional
  public Receipt change(@PathVariable UUID id,@RequestBody Change op,@RequestAttribute(ACTOR) String actor,
                        @RequestAttribute(RIGHTS) Set<String> rights) {
    writer(rights,op);
    if(!Set.of("enable","disable","default","revoke","archive").contains(op.action()) || op.draftVersion()!=null ||
        op.makeDefault() || (!"revoke".equals(op.action()) && op.role()!=null)) throw bad("请核对视频操作");
    var dir=catalog.directory(true);
    var previous=replay(id,op,actor);
    if (previous!=null) return previous;
    var current=catalog.find(id,true).orElseThrow(PublicationStore::conflict);
    if(dir.revision()!=op.expectedRevision() || op.expectedVersion()!=current.version()) throw conflict();
    if ("archive".equals(op.action()) && (id.equals(dir.defaultId()) || op.replacementId()!=null))
      throw bad("请先切换默认视频模型或停用最后一款");
    if("default".equals(op.action()) && !current.enabled()) throw conflict();
    if("revoke".equals(op.action())) {
      String role=ModelConfigurationValidation.role(op.role());
      int affected=jdbc.update("""
          update video_publication_nodes set revoked_at=now() where publication_id=? and role=? and revoked_at is null
          """,id,role);
      if(affected==0) throw bad("没有可撤销的节点");
      // Fence all leases, including previous publications. An already submitted order is never resent.
      jdbc.update("""
          with frozen as (
            update video_jobs j set stage='manual',issue='节点凭据已紧急撤销',lease=null,lease_until=null,next_run_at=null,updated_at=now()
            from video_publication_nodes n where j.node_id=n.id and n.publication_id=? and n.role=? and j.next_run_at is not null
            returning j.task_id,j.node_id
          ), events as (
            insert into video_job_events(task_id,node_id,stage,action,actor,reason)
            select task_id,node_id,'manual','revoke',?,'节点凭据已紧急撤销' from frozen
          )
          update generation_tasks set status='reconciliation_required',claim_token=null,claimed_at=null,
            failure_reason='视频订单待核对',updated_at=now() where id in (select task_id from frozen)
          """,id,role,actor);
    }
    return apply(dir,id,id,op,actor);
  }

  private Receipt apply(VideoCatalog.Directory dir,UUID target,UUID id,Change op,String actor) {
    var current=catalog.find(id,false).orElseThrow(PublicationStore::conflict);
    boolean enable=!Set.of("disable","revoke","archive","import_disabled").contains(op.action());
    UUID next=dir.defaultId();
    if(enable) {
      if (!"import_enabled".equals(op.action()) && !catalog.ready()) throw bad("视频工作节点暂未就绪");
      if (!current.routable() || jdbc.queryForObject("""
          select exists(select from video_publication_nodes where publication_id=? and version=? and revoked_at is not null)
          """,Boolean.class,id,current.version())) throw bad("已撤销节点，请重新配置并发布");
      if (catalog.list().stream().anyMatch(o->o.enabled() && !o.id().equals(id)
          && o.config().name().equalsIgnoreCase(current.config().name()))) throw bad("存在同名视频模型");
      if (op.makeDefault() || op.action().equals("default") || next==null) next=id;
    } else if (id.equals(next)) {
      var others=jdbc.queryForList("select id from video_publications where enabled and id<>?",UUID.class,id);
      if(!others.isEmpty() && !others.contains(op.replacementId())) throw bad("请选择另一个已启用的视频模型作为默认");
      next=others.isEmpty()?null:op.replacementId();
    }
    jdbc.update("update video_publications set enabled=?,sale_revision=sale_revision+1 where id=?",enable,id);
    if ("archive".equals(op.action()))
      jdbc.update("update video_publications set archived_at=now() where id=?",id);
    jdbc.update("update video_catalog set revision=revision+1,default_id=? where singleton",next);
    var result=new Receipt(id,current.version(),enable,dir.revision()+1,next,current.inFlight());
    jdbc.update("""
        insert into video_publication_audits(actor,request_id,request_digest,publication_id,operation,role,
            before_default,after_state,previous_version) values(?,?,?,?,?,?,?,?::jsonb,?)
        """,actor,op.requestId(),digest(target+":"+op),id,op.action(),op.role(),dir.defaultId(),
        json.valueToTree(result).toString(),op.expectedVersion());
    return result;
  }
}
