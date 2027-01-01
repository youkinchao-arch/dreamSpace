package com.dreamspace.admin.models;

import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ImageAdapter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import static com.dreamspace.shared.images.ModelDraft.*;

/** One-shot upgrade of the unchanged, preconfigured catalog. Never write a new key or
 * send a provider request. A failed installation can retry the entire transaction. */
@Component
class CatalogUpgrade69 implements ApplicationRunner {
  private static final String ACTOR="catalog-upgrade-v69";
  private final JdbcTemplate jdbc;
  private final DraftStore drafts;

  CatalogUpgrade69(JdbcTemplate jdbc,DraftStore drafts) {
    this.jdbc=jdbc;
    this.drafts=drafts;
  }
  private record Target(UUID id,int version,String template) {}

  @Override @Transactional
  public void run(ApplicationArguments args) {
    var pending=jdbc.query("""
        select draft_id,source_version,template from catalog_upgrade_v69
        where completed_at is null order by draft_id for update
        """,(rs,n)->new Target(rs.getObject(1,UUID.class),rs.getInt(2),rs.getString(3)));
    if(pending.isEmpty()) return;
    var store=new PublicationStore(jdbc);
    for(var target:pending) {
      var dir=store.lock();
      var state=store.state("draft",target.id());
      var old=drafts.get(target.id(),true,true);
      if(old.version()!=target.version() || state==null || !state.enabled() || !drafts.approved(old))
        throw PublicationStore.conflict();
      var next=upgrade(old,target.template());
      store.upgrade(dir,state,next,ACTOR);
      jdbc.update("update catalog_upgrade_v69 set completed_at=now() where draft_id=?",old.id());
    }
  }
  private Document upgrade(Document old,String template) {
    var c=old.config();
    var cap=Objects.requireNonNull(ImageAdapter.bound(template,c.modelId()));
    var fields=new LinkedHashMap<>(c.fields());
    if(cap.profile().sizedRelay()) fields.put("resolution",cap.options().get("resolution"));
    fields.put("ratio",cap.options().get("ratio"));
    var modes=c.modes().stream().map(m->"reference".equals(m.id()) && cap.profile().sizedRelay() ?
        new Choice(m.id(),cap.profile().editFields(),m.inputs(),m.total(),m.totalMb()) : m).toList();
    var preset=old.preset();
    var params=new PresetRules.Parameters(template,preset.binding().provider(),preset.sourceName(),
        preset.binding().models(),fields,modes,old.pricing().dimensions());
    var op=new PresetRules.Operation(UUID.randomUUID(),"version",preset.code(),preset.revision(),params);
    var receipt=drafts.manage(op,ACTOR,PublicationStore.digest(op.toString()));
    var updated=drafts.current(preset.code(),receipt.version(),true);
    if(jdbc.update("update model_drafts set preset_version=? where id=? and preset_version=?",
        updated.version(),old.id(),preset.version())!=1) throw PublicationStore.conflict();
    boolean relay=cap.profile().sizedRelay();
    String zh=relay?"文生图可指定画幅和尺寸，单图编辑由模型决定尺寸。":c.description();
    String en=relay?"Choose the shape and size for text prompts. The model sizes single-image edits.":c.englishDescription();
    var config=new Config(c.name(),c.englishName(),zh,en,c.sortOrder(),c.preferred(),c.provider(),c.protocol(),
        c.modelId(),c.primary(),c.backup(),fields,modes);
    var nonReady=DraftRules.validate(updated,config,old.keys());
    if(!nonReady.isEmpty() || !DraftRules.adjustments(cap,config).isEmpty()
        || !DraftRules.connectionIssues(cap,config).isEmpty()) throw PublicationStore.conflict();

    var tariff=old.pricing();
    var original=DraftPricing.validate(false,c,tariff);
    var matrix=DraftPricing.validate(false,config,tariff);
    var rows=new ArrayList<>(tariff.rows());
    for(String spec:matrix.specs()) {
      if(original.rows().containsKey(spec))continue;
      // Preserve the point and promotion of the original mode. Never guess a missing price.
      var base=original.rows().get(spec.replaceFirst("resolution=[^|]+","resolution=默认"));
      if(base==null)throw PublicationStore.conflict();
      rows.add(new Price(spec,base.unit(),base.points(),base.promo()));
    }
    var prices=new Pricing(tariff.dimensions(),rows,tariff.promoStart(),tariff.promoEnd());
    var result=new Document(old.id(),old.version()+1,updated,config,old.keys(),prices);
    var complete=DraftPricing.validate(updated,config,prices);
    if(complete.missing()!=0)throw PublicationStore.conflict();
    drafts.append(result,complete,List.of(),List.of("升级自动画幅与图片规格","独立定价沿用原模式价格"),
        ACTOR,UUID.randomUUID(),PublicationStore.digest(old.id()+":"+old.version()),null,null,true);
    return result;
  }
}
