package com.dreamspace.admin.models;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import com.dreamspace.shared.images.DraftPricing;
import static com.dreamspace.shared.images.ModelDraft.*;

/** A separate store from the active model/endpoint tables. Every lookup pins a preset and draft revision. */
@Repository
class DraftStore {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  DraftStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  private <T> T decode(String raw, Class<T> type) {
    try { return json.readValue(raw,type); }
    catch (JsonProcessingException ex) { throw new ResponseStatusException(HttpStatus.CONFLICT,"请检查已保存的模型版本"); }
  }

  private String encode(Object value) {
    try { return json.writeValueAsString(value); }
    catch (JsonProcessingException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"草稿格式错误"); }
  }

  private static final String CATALOG = """
      select p.*,h.revision,h.archived,
        (select count(*) from model_drafts d where d.preset_code=p.code) as configured,
        (select count(*) from model_drafts d where d.preset_code=p.code and (
          exists(select from image_publications i where i.draft_id=d.id and i.enabled)
          or exists(select from video_publications v where v.draft_id=d.id and v.enabled))) as on_sale
      from model_presets p join model_preset_heads h on h.code=p.code
      """;

  private Preset preset(ResultSet rs, int n) throws SQLException {
    return readPreset(rs,rs.getInt("version"));
  }

  private Preset readPreset(ResultSet rs,int version) throws SQLException {
    String binding=rs.getString("binding");
    return new Preset(rs.getString("code"),version,rs.getString("media"),rs.getString("source_name"),
        decode(rs.getString("definition"), Definition.class),rs.getInt("configured"),
        binding==null?null:decode(binding,Binding.class),rs.getInt("revision"),rs.getBoolean("archived"),rs.getInt("on_sale"));
  }

  List<Preset> presets() { return presets(false); }

  List<Preset> presets(boolean archived) {
    return jdbc.query(CATALOG+" where p.version=h.current_version and h.archived=? order by p.code",this::preset,archived);
  }

  List<Preset> templates() {
    var rows=jdbc.query(CATALOG+" where p.binding is null and p.version=1 order by p.code",this::preset);
    rows.addAll(RelayTemplates.ALL);
    return rows;
  }

  Preset current(String code,int version,boolean lock) {
    return jdbc.query(CATALOG+" where p.code=? and p.version=? and p.version=h.current_version and not h.archived"
        +(lock?" for share of h":""),this::preset,code,version).stream().findFirst()
        .orElseThrow(()->new ResponseStatusException(HttpStatus.CONFLICT,"预设已更新或删除，请刷新预设库后重新选择"));
  }

  Preset preset(String code, int version) {
    return jdbc.query(CATALOG + " where p.code=? and p.version=?",this::preset,code,version).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"指定预设或版本不存在"));
  }

  PresetRules.Receipt manage(PresetRules.Operation op,String actor,String digest) {
    PresetRules.check(op);
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",rs->{}, "preset:"+actor+":"+op.requestId());
    var replay=jdbc.query("""
        select * from model_preset_audits where actor=? and request_id=?
        """,(rs,n)->{
      if (!digest.equals(rs.getString("request_digest"))) throw conflict("请求标识已使用，请重新提交");
      return new PresetRules.Receipt(rs.getString("code"),rs.getInt("version"),rs.getInt("revision"),
          "archive".equals(rs.getString("operation")));
    },actor,op.requestId());
    if (!replay.isEmpty()) return replay.getFirst();

    boolean create="create".equals(op.action()),archive="archive".equals(op.action());
    String code=create?"P"+UUID.randomUUID().toString().replace("-","").substring(0,15):op.code();
    int version=1,revision=op.expectedRevision()+1;
    Preset previous=null;
    if (!create) {
      previous=jdbc.query(CATALOG+" where h.code=? and p.version=h.current_version for update of h",this::preset,code)
          .stream().findFirst().orElseThrow(()->conflict("预设不存在，请刷新预设库"));
      if (previous.revision()!=op.expectedRevision() || previous.archived()!=op.action().equals("restore"))
        throw conflict("预设已变更，请刷新预设库后重试");
      version=previous.version()+(op.parameters()!=null?1:0);
    }
    if (op.parameters()!=null) {
      String contract=op.parameters().template();
      var template=RelayTemplates.ALL.stream().filter(t->t.code().equals(contract)).findFirst()
          .orElseGet(()->preset(contract,1));
      if (previous!=null && !previous.media().equals(template.media())) throw ModelConfigurationValidation.bad("新增版本不能改变媒体类型");
      var p=PresetRules.build(op.parameters(),template,code,version);
      jdbc.update("insert into model_presets(code,version,media,source_name,definition,binding) values(?,?,?,?,?::jsonb,?::jsonb)",
          code,version,p.media(),p.sourceName(),encode(p.definition()),encode(p.binding()));
    }
    if (create) jdbc.update("insert into model_preset_heads(code,current_version) values(?,?)",code,version);
    else jdbc.update("update model_preset_heads set current_version=?,revision=?,archived=? where code=?",
        version,revision,archive,code);
    jdbc.update("""
        insert into model_preset_audits(actor,request_id,request_digest,operation,code,version,revision)
        values(?,?,?,?,?,?,?)
        """,actor,op.requestId(),digest,op.action(),code,version,revision);
    return new PresetRules.Receipt(code,version,revision,archive);
  }

  void importPreset(Preset p,boolean head,boolean archived,String actor) {
    jdbc.update("insert into model_presets(code,version,media,source_name,definition,binding) values(?,?,?,?,?::jsonb,?::jsonb)",
        p.code(),p.version(),p.media(),p.sourceName(),encode(p.definition()),encode(p.binding()));
    if(head)jdbc.update("insert into model_preset_heads(code,current_version,revision,archived) values(?,?,?,?)",
        p.code(),p.version(),p.version(),archived);
    jdbc.update("""
        insert into model_preset_audits(actor,request_id,request_digest,operation,code,version,revision)
        values(?,?,?,'create',?,?,?)
        """,actor,UUID.randomUUID(),PublicationStore.digest("transfer:"+p.code()+":"+p.version()),p.code(),p.version(),p.version());
  }

  private static ResponseStatusException conflict(String reason) {
    return new ResponseStatusException(HttpStatus.CONFLICT,reason);
  }

  private static final String CURRENT = """
      from model_drafts d join model_draft_versions v on v.draft_id=d.id and v.version=d.version
      join model_presets p on p.code=d.preset_code and p.version=d.preset_version
      join model_preset_heads h on h.code=p.code
      """;
  private static final String NOT_ARCHIVED = """
      and not exists (select from image_publications i join model_archives x on x.model_id=i.model_id
                      where i.draft_id=d.id)
      and not exists (select from video_publications va where va.draft_id=d.id and va.archived_at is not null)
      """;
  private static final String KEYS = """
      exists(select 1 from model_draft_credentials k where k.draft_id=d.id and k.role='primary') as has_primary,
      exists(select 1 from model_draft_credentials k where k.draft_id=d.id and k.role='backup') as has_backup
      """;

  private static Keys keys(ResultSet rs) throws SQLException {
    return new Keys(rs.getBoolean("has_primary"),rs.getBoolean("has_backup"));
  }

  private static List<String> strings(ResultSet rs, String column) throws SQLException {
    return Arrays.asList((String[])rs.getArray(column).getArray());
  }

  Document get(UUID id, boolean forUpdate, boolean prices) {
    // Lock the head before joining versions: an editor queued behind another save must see its new version.
    if (forUpdate) jdbc.queryForList("select id from model_drafts where id=? for update",id);
    String select = "select d.*,v.configuration,v.dimensions,v.promo_start,v.promo_end," + KEYS + CURRENT + " where d.id=? " + NOT_ARCHIVED;
    return jdbc.query(select, (rs, n) -> {
      int version = rs.getInt("version");
      Preset preset = preset(rs.getString("preset_code"),rs.getInt("preset_version"));
      Config config = decode(rs.getString("configuration"),Config.class);
      Pricing pricing = prices ? new Pricing(strings(rs,"dimensions"),rows(id,version),
          rs.getObject("promo_start",OffsetDateTime.class),rs.getObject("promo_end",OffsetDateTime.class)) : null;
      return new Document(id,version,preset,config,keys(rs),pricing);
    },id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"未找到该草稿"));
  }

  Document version(UUID id,int version) {
    return jdbc.queryForObject("""
        select d.preset_code,coalesce(h.preset_version,d.preset_version) preset_version,v.*
        from model_drafts d join model_draft_versions v on d.id=v.draft_id
        left join model_draft_preset_history h on (h.draft_id,h.version)=(v.draft_id,v.version)
        where v.draft_id=? and v.version=?
        """,(rs,i)->new Document(id,version,preset(rs.getString("preset_code"),rs.getInt("preset_version")),
            decode(rs.getString("configuration"),Config.class),new Keys(false,false),
            new Pricing(strings(rs,"dimensions"),rows(id,version),rs.getObject("promo_start",OffsetDateTime.class),
                rs.getObject("promo_end",OffsetDateTime.class))),id,version);
  }

  private List<Price> rows(UUID id, int version) {
    return jdbc.query("select spec,unit,points,promo from model_draft_prices where draft_id=? and version=? order by spec",
        (rs,n) -> new Price(rs.getString("spec"),rs.getString("unit"),rs.getInt("points"),
            rs.getObject("promo",Integer.class)),id,version);
  }

  Page<Summary> list(String media, String query, String status, boolean prices, int offset, int limit) {
    String filter = switch (status) {
      case "incomplete" -> " and cardinality(v.missing_config)>0";
      case "unpriced" -> " and v.missing_count>0";
      case "valid" -> " and cardinality(v.missing_config)=0 and v.missing_count=0";
      case "all" -> "";
      default -> throw ModelConfigurationValidation.bad("草稿状态无效");
    };
    String where = CURRENT + """
        where p.media=? and not exists (
          select 1 from image_publications a join image_publication_versions r
            on r.publication_id=a.id and r.version=a.current_version
          where a.draft_id=d.id and r.draft_version=d.version
        ) and not exists (
          select 1 from video_publications a join video_publication_versions r
            on r.publication_id=a.id and r.version=a.current_version
          where a.draft_id=d.id and r.draft_version=d.version
        ) and strpos(lower(concat_ws(' ',p.code,p.source_name,v.configuration->>'name',
          v.configuration->>'provider',v.configuration->>'modelId')),lower(?))>0
        """ + NOT_ARCHIVED + filter;
    int total = jdbc.queryForObject("select count(*) " + where,Integer.class,media,query);
    String extra = prices ? """
        ,v.price_count,v.missing_count,(v.price_approved_by is not null and v.price_scope_digest is not null) as confirmed,
        (select min(case when now()>=v.promo_start and now()<v.promo_end then coalesce(r.promo,r.points) else r.points end)
          from model_draft_prices r where r.draft_id=d.id and r.version=d.version) as starting,
        (select min(r.unit) from model_draft_prices r where r.draft_id=d.id and r.version=d.version
          having count(distinct r.unit)=1) as unit
        """ : "";
    var items = jdbc.query("select d.*,p.code,p.media,p.source_name,p.definition,p.binding,h.revision,h.archived,0 configured,0 on_sale,v.configuration,v.missing_config," + KEYS + extra + where
        + " order by d.updated_at desc,d.id limit ? offset ?", (rs,n) -> {
      Config config = decode(rs.getString("configuration"),Config.class);
      var pinned=readPreset(rs,rs.getInt("preset_version"));
      var cap=pinned.capability();
      var video=pinned.videoCapability();
      var labels=new java.util.HashMap<String,String>();
      pinned.definition().modes().forEach(mode->labels.put(mode.id(),mode.label()));
      if (video!=null) video.modes().forEach(mode->labels.put(mode.id(),mode.label()));
      var missing=new java.util.ArrayList<>(strings(rs,"missing_config"));
      missing.addAll(DraftRules.connectionIssues(cap,config));
      return new Summary(rs.getObject("id",UUID.class),rs.getInt("version"),rs.getString("preset_code"),
          rs.getInt("preset_version"),config.name(),config.modelId(),config.modes().stream().map(Choice::id).toList(),
          config.modes().stream().map(m->labels.getOrDefault(m.id(),m.id())).toList(),
          keys(rs),config.backup()!=null,missing,prices?rs.getInt("missing_count"):null,
          prices?rs.getInt("price_count"):null,prices?rs.getObject("starting",Integer.class):null,
          prices?rs.getString("unit"):null,rs.getObject("updated_at",OffsetDateTime.class),prices?rs.getBoolean("confirmed"):null,video!=null?video.adjustments(config):DraftRules.adjustments(cap,config),cap!=null||video!=null);
    },media,query,limit,offset);
    return new Page<>(items,total);
  }

  Page<Change> history(int offset, int limit, boolean prices) {
    int total = jdbc.queryForObject("select count(*) from model_draft_versions",Integer.class);
    var items = jdbc.query("""
        select v.draft_id,v.version,d.preset_code,v.configuration->>'name' as name,
               v.changed_by,v.created_at,v.changes
          from model_draft_versions v join model_drafts d on d.id=v.draft_id
         order by v.created_at desc,v.draft_id,v.version desc limit ? offset ?
        """,(rs,n) -> new Change(rs.getObject("draft_id",UUID.class),rs.getInt("version"),rs.getString("preset_code"),
        rs.getString("name"),rs.getString("changed_by"),rs.getObject("created_at",OffsetDateTime.class),
        visible(strings(rs,"changes"),prices)),limit,offset);
    return new Page<>(items,total);
  }

  static List<String> visible(List<String> changes, boolean prices) {
    return changes.stream().map(v -> !prices && v.startsWith("独立定价") ? "配置更新" : v).toList();
  }

  Optional<Saved> replay(String actor, UUID requestId, String digest) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> {}, actor + ":" + requestId);
    return jdbc.query("""
        select draft_id,version,request_digest from model_draft_versions where changed_by=? and request_id=?
        """,(rs,n) -> {
      if (!digest.equals(rs.getString("request_digest")))
        throw new ResponseStatusException(HttpStatus.CONFLICT,"保存标识已经使用，请重新提交");
      return new Saved(rs.getObject("draft_id",UUID.class),rs.getInt("version"));
    },actor,requestId).stream().findFirst();
  }

  Saved append(Document doc, DraftPricing.Matrix matrix, List<String> missing, List<String> changes,
               String actor, UUID requestId, String digest, String primary, String backup, boolean suppliedPrices) {
    UUID id = doc.id();
    if (doc.version()==1) {
      jdbc.update("insert into model_drafts(id,preset_code,preset_version,version) values(?,?,?,1)",
          id,doc.preset().code(),doc.preset().version());
    } else if (jdbc.update("update model_drafts set version=?,updated_at=now() where id=? and version=?",
        doc.version(),id,doc.version()-1) != 1) throw conflict();

    Pricing prices = doc.pricing();
    String scope = matrix.missing()==0 ? priceScope(doc) : null;
    String approved = null;
    if (scope != null) {
      if (suppliedPrices) approved = actor; // permission was checked by the controller
      else if (doc.version()>1) approved = approvedBy(id, doc.version()-1, scope);
    }
    jdbc.update("""
        insert into model_draft_versions(draft_id,version,configuration,dimensions,price_count,missing_count,
            missing_config,promo_start,promo_end,changed_by,changes,request_id,request_digest,price_approved_by,price_scope_digest)
        values(?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?)
        """,id,doc.version(),encode(doc.config()),prices.dimensions().toArray(String[]::new),matrix.specs().size(),
        matrix.missing(),missing.toArray(String[]::new),prices.promoStart(),prices.promoEnd(),actor,
        changes.toArray(String[]::new),requestId,digest,approved,approved==null?null:scope);
    if (!prices.rows().isEmpty()) jdbc.batchUpdate("""
        insert into model_draft_prices(draft_id,version,spec,unit,points,promo) values(?,?,?,?,?,?)
        """,prices.rows(),250,(ps,row) -> {
      ps.setObject(1,id);
      ps.setInt(2,doc.version());
      ps.setString(3,row.spec());
      ps.setString(4,row.unit());
      ps.setInt(5,row.points());
      ps.setObject(6,row.promo(),Types.INTEGER);
    });
    credential(id,"primary",primary);
    credential(id,"backup",backup);
    if (doc.config().backup() == null && doc.version()>1)
      jdbc.update("delete from model_draft_credentials where draft_id=? and role='backup'",id);
    return new Saved(id,doc.version());
  }

  boolean approved(Document doc) {
    return approvedBy(doc.id(),doc.version(),priceScope(doc))!=null;
  }

  private String approvedBy(UUID id, int version, String digest) {
    return jdbc.query("""
        select price_approved_by from model_draft_versions
        where draft_id=? and version=? and price_scope_digest=? and price_approved_by is not null
        """,rs -> rs.next()?rs.getString(1):null,id,version,digest);
  }

  // JSONB can reorder keys and PostgreSQL stores instants at microsecond precision.
  // Hash only the agreed product and tariff, not the operator's display copy or connection.
  private String priceScope(Document d) {
    var p=d.pricing();
    var scope=Arrays.asList(d.preset().code(),d.preset().version(),d.config().modelId(),
        d.config().protocol(),d.config().fields(),d.config().modes(),p.dimensions(),
        p.rows().stream().sorted(Comparator.comparing(Price::spec)).toList(),
        p.promoStart()==null?null:p.promoStart().toInstant().toEpochMilli(),
        p.promoEnd()==null?null:p.promoEnd().toInstant().toEpochMilli());
    try {
      byte[] bytes=json.writer().with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
          .writeValueAsBytes(scope);
      return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (java.security.NoSuchAlgorithmException|JsonProcessingException e) {
      throw new IllegalStateException("Cannot identify price scope",e);
    }
  }

  private void credential(UUID id, String role, String encrypted) {
    if (encrypted != null) jdbc.update("""
        insert into model_draft_credentials(draft_id,role,encrypted_secret) values(?,?,?)
        on conflict(draft_id,role) do update set encrypted_secret=excluded.encrypted_secret
        """,id,role,encrypted);
  }

  static ResponseStatusException conflict() {
    return new ResponseStatusException(HttpStatus.CONFLICT,"草稿已由其他管理员更新，请重新加载最新版本后再编辑");
  }
}
