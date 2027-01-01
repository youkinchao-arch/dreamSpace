package com.dreamspace.admin.models;

import com.dreamspace.admin.settings.PricingSettingsService;
import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ModelDraft.*;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

import static com.dreamspace.admin.models.ModelConfigurationValidation.bad;
import static com.dreamspace.admin.models.TransferData.*;
import static com.dreamspace.admin.models.TransferPlan.*;

@Service
class ModelTransferService {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final DraftStore drafts;
  private final AiTagModelAdminController tags;
  private final VideoPublicationController videos;
  private final ModelAdminController legacy;
  private final PricingSettingsService pricing;
  private final CredentialCipher cipher;
  private final TransferReader reader;
  private final PublicationStore images;

  ModelTransferService(JdbcTemplate jdbc, ObjectMapper json, DraftStore drafts, AiTagModelAdminController tags,
      VideoPublicationController videos, ModelAdminController legacy, PricingSettingsService pricing,
      @Value("${dream-space.admin.credential-encryption-key:}") String key,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previous) {
    this.jdbc=jdbc;this.json=json;this.drafts=drafts;this.tags=tags;this.videos=videos;this.legacy=legacy;
    this.pricing=pricing;this.cipher=new CredentialCipher(key,previous);
    this.reader=new TransferReader(jdbc,drafts,cipher);
    this.images=new PublicationStore(jdbc);
  }

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public TransferData snapshot(){return reader.read();}

  @Transactional(isolation=Isolation.REPEATABLE_READ)
  public Report preview(TransferData incoming,String fileDigest,String actor) {
    var plan=new TransferPlan(jdbc,drafts,tags,pricing,incoming,reader.read());
    var report=plan.report(null);
    if(report.counts().conflicts()>0)return report;
    jdbc.update("delete from model_transfer_previews where expires_at<=now()");
    UUID receipt=jdbc.queryForObject("""
        insert into model_transfer_previews(actor,file_digest,target_revision) values(?,?,?) returning id
        """,UUID.class,actor,fileDigest,revision());
    return plan.report(receipt);
  }

  /** Use the revision of every mutable input, including draft-only edits, not just live catalog revisions. */
  private String revision() {
    return jdbc.queryForObject("""
        select encode(sha256(convert_to(concat_ws('|',
          (select revision from image_catalog),(select revision from video_catalog),
          (select revision from image_pricing_config),
          (select string_agg(code||':'||revision,',' order by code) from model_preset_heads),
          (select string_agg(id::text||':'||version,',' order by id) from model_drafts),
          (select string_agg(id::text||':'||version,',' order by id) from ai_tag_model_configs),
          (select string_agg(id::text||':'||xmin::text,',' order by id) from models),
          (select string_agg(id::text||':'||xmin::text,',' order by id) from model_providers),
          (select string_agg(id::text||':'||credential_id,',' order by id) from model_endpoints),
          (select enabled from system_tag_analysis_settings where id=1)
        ),'UTF8')),'hex')
        """,String.class);
  }

  @Transactional
  public Counts apply(TransferData incoming,String fileDigest,String actor,UUID requestId,UUID previewId) {
    if(previewId==null)throw bad("请先检查工作簿");
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},"transfer:"+actor+":"+requestId);
    var previous=jdbc.queryForList("""
        select file_digest,summary::text summary from model_transfer_audits
        where actor=? and operation='import' and request_id=?
        """,actor,requestId);
    if(!previous.isEmpty()) {
      if(!fileDigest.equals(previous.getFirst().get("file_digest")))throw stale();
      try{return json.readValue((String)previous.getFirst().get("summary"),Counts.class);}
      catch(Exception invalid){throw stale();}
    }
    // Finish expensive Office checks before taking this short write fence. Existing jobs keep their snapshots.
    jdbc.execute("set local lock_timeout='8s'");
    jdbc.execute("""
        lock table image_catalog,video_catalog,model_preset_heads,model_drafts,models,model_providers,
          model_endpoints,ai_tag_model_configs,system_tag_analysis_settings,image_pricing_config
        in share row exclusive mode
        """);
    var proof=jdbc.queryForList("""
        select target_revision from model_transfer_previews where id=? and actor=? and file_digest=?
          and expires_at>clock_timestamp() for update
        """,String.class,previewId,actor,fileDigest);
    if(proof.size()!=1 || !revision().equals(proof.getFirst())) throw stale();
    var plan=new TransferPlan(jdbc,drafts,tags,pricing,incoming,reader.read());
    var counts=plan.report(null).counts();
    if(counts.conflicts()!=0)throw stale();
    install(plan,actor);
    audit(actor,"import",requestId,fileDigest,counts);
    jdbc.update("delete from model_transfer_previews where id=?",previewId);
    return counts;
  }
  private static ResponseStatusException stale(){
    return new ResponseStatusException(HttpStatus.CONFLICT,"文件、目标配置或检查凭证已变化，请重新检查后再导入");
  }

  public void audit(String actor,String action,UUID request,String fileDigest,Object summary) {
    String encoded;
    try{encoded=json.writeValueAsString(summary);}
    catch(Exception invalid){throw bad("无法保存迁移结果");}
    jdbc.update("""
        insert into model_transfer_audits(actor,operation,request_id,file_digest,summary)
          values(?,?,?,?,?::jsonb)
        """,actor,action,request,fileDigest,encoded);
  }

  private void install(TransferPlan plan,String actor) {
    for(var t:plan.newPresets) {
      var p=plan.preset(t.code(),t.version());
      drafts.importPreset(p,t.current(),t.archived(),actor);
    }
    if(plan.newTariff!=null)pricing.save("image",plan.newTariff,actor);
    for(var group:plan.newModels.values()) {
      int version=0;
      for(var m:group) {
        var preset=plan.preset(m.code(),m.presetVersion());
        var keys=new Keys(m.primary()!=null,m.backup()!=null);
        var doc=new Document(m.id(),++version,preset,m.config(),keys,m.pricing());
        var missing=DraftRules.validate(preset,m.config(),keys);
        var matrix=DraftPricing.validate(preset,m.config(),m.pricing());
        drafts.append(doc,matrix,missing,List.of("导入加密工作簿"),actor,UUID.randomUUID(),
            PublicationStore.digest("transfer:"+m.id()+":"+version),encrypt(m.primary()),encrypt(m.backup()),m.approved());
        if(version>1)jdbc.update("""
            delete from model_draft_credentials where draft_id=? and ((role='primary' and not ?) or (role='backup' and not ?))
            """,m.id(),keys.primary(),keys.backup());
        if(m.stage().equals("发布"))release(m,doc,actor);
      }
    }

    for(var old:plan.newLegacy.stream().sorted(Comparator.comparing(Legacy::stage)).toList()) {
      UUID id=legacy.restore(old,actor);
      if(id!=null)restoreRevocations(false,id,old.primaryRevoked(),old.backupRevoked());
    }
    for(var tag:plan.newTags)tags.importConfiguration(tag,actor);
  }

  private String encrypt(String value){return value==null?null:cipher.encrypt(value);}

  private void release(Model m,Document doc,String actor) {
    UUID id;
    if(doc.preset().video())id=videos.restore(doc,m.enabled(),m.preferred(),actor);
    else {
      var dir=images.lock();
      var op=new PublicationStore.Change(UUID.randomUUID(),dir.revision(),0,doc.version(),
          m.enabled()?"publish":"import_disabled",m.preferred(),null,null);
      id=images.publish(dir,null,doc,op,actor,cipher).id();
    }
    restoreRevocations(doc.preset().video(),id,m.primaryRevoked(),m.backupRevoked());
  }

  private void restoreRevocations(boolean video,UUID id,boolean primary,boolean backup) {
    for(String role:List.of("primary","backup")) {
      if(role.equals("primary")?!primary:!backup)continue;
      int changed=jdbc.update(video ? """
          update video_publication_nodes set revoked_at=now() where publication_id=? and role=?
          """ : """
          update provider_credentials set status='disabled' where id in
            (select credential_id from image_publication_nodes where publication_id=? and role=?)
          """,id,role);
      if(changed!=1)throw stale();
    }
  }
}
