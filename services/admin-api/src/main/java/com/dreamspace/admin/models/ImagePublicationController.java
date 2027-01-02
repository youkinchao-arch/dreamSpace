package com.dreamspace.admin.models;

import com.dreamspace.shared.credits.PricingWindow;
import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ImageCatalog;
import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;

import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;
import com.dreamspace.admin.models.PublicationStore.Change;
import com.dreamspace.admin.models.PublicationStore.Receipt;
import static com.dreamspace.shared.images.ModelDraft.*;

@RestController
@RequestMapping("/api/admin/models")
public class ImagePublicationController {
  @RestControllerAdvice(assignableTypes=ImagePublicationController.class)
  @Order(Ordered.HIGHEST_PRECEDENCE)
  static class Errors extends ModelAdminErrorHandler {}
  private static final String RIGHTS="dreamspace.admin.permissions";
  private static final String ACTOR="dreamspace.admin.employeeNo";
  private final JdbcTemplate jdbc;
  private final ImageCatalog catalog;
  private final PublicationStore store;
  private final DraftStore drafts;
  private final CredentialCipher cipher;

  public ImagePublicationController(JdbcTemplate jdbc,ObjectMapper json,DraftStore drafts,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc=jdbc;
    catalog=new ImageCatalog(jdbc,json);
    store=new PublicationStore(jdbc);
    this.drafts=drafts;
    cipher=new CredentialCipher(activeKey,previousKeys);
  }

  record Entry(UUID id,UUID modelId,UUID draftId,Integer draftVersion,Integer draftHead,String name,int version,boolean enabled,
               boolean available,boolean reference,boolean backup,boolean pendingChanges,int inFlight,String priceSource,Integer minimum,
               List<String> resolutions,List<String> modes,int maxReferences,
               @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
               com.dreamspace.shared.video.VideoMaterials materials) {}
  record Directory(long revision,UUID defaultId,List<Entry> items) {}
  record Readiness(long revision,UUID defaultId,int version,int draftVersion,boolean approved,List<String> missing,
                   List<String> changes,String requestPath,List<PriceDifference> priceDifferences,Integer minimum) {}
  record PriceDifference(String spec,Integer before,Integer after,Integer beforePromo,Integer afterPromo,String beforeUnit,String afterUnit) {}

  @GetMapping("/publications")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Directory list(@RequestAttribute(RIGHTS) Set<String> permissions) {
    var dir=catalog.directory(false);
    boolean priced=permissions.contains("system_settings.read");
    var now=Instant.now();
    Integer global=priced?jdbc.queryForObject("""
        select case when promo_starts_at<=now() and promo_ends_at>now()
            and promo_2k_points is not null and promo_4k_points is not null
            then least(promo_2k_points,promo_4k_points) else least(standard_2k_points,standard_4k_points) end
        from image_pricing_config where singleton
        """,Integer.class):null;
    record Status(Integer head,boolean backup,boolean pending,int inFlight) {}
    var statuses=jdbc.query("""
        select a.id,d.version,
            exists(select 1 from image_publication_nodes n where n.publication_id=a.id and n.version=a.current_version and n.role='backup'),
            case when a.draft_id is null then (%s) else d.version<>v.draft_version end,
            (select count(*) from generation_tasks t where t.image_publication_id=a.id
              and t.status in ('queued','running','reviewing','reconciliation_required'))
        from image_publications a join image_publication_versions v on v.publication_id=a.id and v.version=a.current_version
        join models m on m.id=a.model_id join model_providers p on p.id=m.provider_id
        left join model_drafts d on a.draft_id=d.id
        """.formatted(PublicationStore.LEGACY_DIFFERENCE),rs->{
      Map<UUID,Status> states=new HashMap<>();
      while (rs.next()) states.put(rs.getObject(1,UUID.class),
          new Status(rs.getObject(2,Integer.class),rs.getBoolean(3),rs.getBoolean(4),rs.getInt(5)));
      return states;
    });
    List<Entry> entries=new ArrayList<>();
    for (var o : catalog.offers(true)) {
      Integer minimum=global;
      if (!o.legacy() && priced) {
        minimum=minimum(o.prices(),now);
      }
      var state=statuses.get(o.id());
      entries.add(new Entry(o.id(),o.modelId(),o.draftId(),o.draftVersion(),state.head(),o.name(),o.version(),o.enabled(),
          o.available(),o.reference(),state.backup(),state.pending(),state.inFlight(),o.legacy()?"system":"independent",minimum,
          o.legacy()?List.of("2K","4K"):o.config().fields().get("resolution"),
          o.legacy()?(o.reference()?List.of("text","reference"):List.of("text")):o.config().modes().stream().map(Choice::id).toList(),o.maxReferences(),null));
    }
    return new Directory(dir.revision(),dir.defaultId(),entries);
  }

  @GetMapping("/publications/history")
  public List<Map<String,Object>> history() {
    return jdbc.queryForList("""
        select h.actor,h.operation,h.created_at,h.publication_id,v.display_name,
            h.before_state->>'version' as previous_version,h.after_state->>'version' as version,
            h.before_state->>'defaultId' as before_default,h.after_state->>'defaultId' as after_default,
            h.before_state->>'role' as role
        from image_publication_audits h join image_publication_versions v
          on v.publication_id=h.publication_id and v.version=(h.after_state->>'version')::integer
        order by h.created_at desc,h.id desc limit 100
        """);
  }

  @GetMapping("/drafts/{id}/readiness")
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Readiness readiness(@PathVariable UUID id,@RequestAttribute(RIGHTS) Set<String> permissions) {
    var dir=catalog.directory(false);
    var current=store.state("draft",id);
    var doc=drafts.get(id,false,true);
    boolean prices=permissions.contains("system_settings.read");
    boolean approved=drafts.approved(doc);
    var changes=new ArrayList<String>();
    Pricing before=null;
    if (current==null) changes.add("首次发布");
    else {
      var old=catalog.find(current.id(),false).orElseThrow();
      var previous=drafts.version(id,old.draftVersion());
      before=previous.pricing();
      changes.addAll(DraftStore.visible(DraftRules.changes(previous,doc.config(),doc.pricing(),false,false),prices));
      if (old.draftVersion()!=doc.version()) changes.add("草稿 V"+old.draftVersion()+" → V"+doc.version());
    }
    return new Readiness(dir.revision(),dir.defaultId(),current==null?0:current.version(),doc.version(),approved,
        issues(doc,approved,prices),changes,requestPaths(doc),
        prices ? priceDifferences(before,doc.pricing()) : List.of(),prices?minimum(doc.pricing(),Instant.now()):null);
  }

  private static String requestPaths(Document doc) {
    var cap=doc.preset().capability();
    if (cap==null || doc.config().primary().url().isBlank()) return null;
    // An invalid historical address must still be editable; issues() explains why it cannot be published.
    String url=doc.config().primary().url();
    try { com.dreamspace.shared.images.ImageApi.base(url); }
    catch (IllegalArgumentException invalid) { return null; }
    var paths=cap.paths();
    return doc.config().modes().stream()
        .map(mode->paths.get("reference".equals(mode.id()) && paths.size()>1 ? 1 : 0))
        .distinct().map(path->com.dreamspace.shared.images.ImageApi.endpoint(url,path).getRawPath())
        .collect(java.util.stream.Collectors.joining(" · "));
  }

  private static Integer minimum(Pricing p,Instant now) {
    boolean promo=PricingWindow.active(p.promoStart(),p.promoEnd(),now);
    return p.rows().stream().map(v->promo && v.promo()!=null?v.promo():v.points()).min(Integer::compare).orElse(null);
  }

  static List<PriceDifference> priceDifferences(Pricing before,Pricing after) {
    var previous=new HashMap<String,Price>();
    if (before!=null) for (var row:before.rows()) previous.put(row.spec(),row);
    var changed=new ArrayList<PriceDifference>();
    for (var row:after.rows()) {
      var old=previous.remove(row.spec());
      if (!row.equals(old)) changed.add(new PriceDifference(row.spec(),old==null?null:old.points(),row.points(),
          old==null?null:old.promo(),row.promo(),old==null?null:old.unit(),row.unit()));
    }
    previous.values().forEach(row->changed.add(new PriceDifference(row.spec(),row.points(),null,row.promo(),null,row.unit(),null)));
    return changed.stream().sorted(Comparator.comparing(PriceDifference::spec)).toList();
  }

  private List<String> issues(Document doc,boolean approved,boolean prices) {
    Config c=doc.config();
    List<String> missing=new ArrayList<>();
    ImageAdapter capability=doc.preset().capability();
    if (capability==null || doc.preset().video()) {
      missing.add("此预设尚未接入生成服务，只能保存和试算，暂不能发布");
      return missing;
    }
    try { missing.addAll(DraftRules.validate(doc.preset(),c,doc.keys())); }
    catch (org.springframework.web.server.ResponseStatusException invalid) {
      if (invalid.getStatusCode().value()!=400) throw invalid;
      missing.add(invalid.getReason());
      return missing;
    }
    missing.addAll(DraftRules.connectionIssues(capability,c));
    missing.addAll(DraftRules.adjustments(capability,c));
    var matrix=DraftPricing.validate(doc.preset(),c,doc.pricing());
    if (matrix.missing()>0 || !approved)
      missing.add(prices && matrix.missing()>0?matrix.missing()+" 个规格待定价":"请由有定价权限的管理员保存并确认价格表");
    return missing;
  }

  private void requireWriter(Set<String> rights) {
    if (!rights.containsAll(Set.of("models.read","models.write"))) throw new org.springframework.web.server.ResponseStatusException(
        org.springframework.http.HttpStatus.FORBIDDEN,"缺少模型读写权限");
  }

  @PostMapping("/drafts/{id}/publish")
  @Transactional
  public Receipt publish(@PathVariable UUID id,@RequestBody Change op,@RequestAttribute(ACTOR) String actor,
                         @RequestAttribute(RIGHTS) Set<String> rights) {
    requireWriter(rights);
    if (!"publish".equals(op.action()) || op.draftVersion()==null || op.replacementId()!=null || op.role()!=null)
      throw bad("请指定待发布的草稿版本");
    var dir=store.lock();
    var replay=store.replay(id,op,actor);
    if (replay!=null) return replay;
    var current=store.state("draft",id);
    store.check(dir,op,current);
    var doc=drafts.get(id,true,true);
    if (doc.version()!=op.draftVersion()) throw DraftStore.conflict();
    var missing=issues(doc,drafts.approved(doc),rights.contains("system_settings.read"));
    if (!missing.isEmpty()) throw bad(String.join("；",missing));
    if (current!=null && Objects.equals(catalog.find(current.id(),false).orElseThrow().draftVersion(),doc.version()))
      throw bad("该版本已经发布，请在已发布列表操作");
    return store.publish(dir,current,doc,op,actor,cipher);
  }

  @PatchMapping("/publications/{id}")
  @Transactional
  public Receipt change(@PathVariable UUID id,@RequestBody Change op,@RequestAttribute(ACTOR) String actor,
                         @RequestAttribute(RIGHTS) Set<String> rights) {
    requireWriter(rights);
    if (op.action()==null || !Set.of("enable","disable","default","revoke","archive").contains(op.action())
        || op.draftVersion()!=null || op.makeDefault() || (!"revoke".equals(op.action()) && op.role()!=null))
      throw bad("请检查启停或默认模型操作");
    if ("revoke".equals(op.action()) && !rights.contains("models.credentials.rotate"))
      throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"缺少凭据撤销权限");
    var dir=store.lock();
    var replay=store.replay(id,op,actor);
    if (replay!=null) return replay;
    var current=store.state("id",id);
    store.check(dir,op,current);
    if ("archive".equals(op.action()) && (id.equals(dir.defaultId()) || op.replacementId()!=null))
      throw bad("请先切换默认图片模型或停用最后一款");
    return store.apply(dir,current,id,id,op,actor);
  }
}
