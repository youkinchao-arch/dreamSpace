package com.dreamspace.admin.models;

import com.dreamspace.admin.models.AiTagModelAdminController.AiTagModelConfigRequest;
import com.dreamspace.admin.models.ModelAdminController.*;
import com.dreamspace.shared.images.ModelDraft.*;
import com.dreamspace.shared.security.CredentialCipher;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.OffsetDateTime;
import java.util.*;

import static com.dreamspace.admin.models.TransferData.*;

/** Snapshot under a single database transaction; no dependency on the current UI page or filters. */
final class TransferReader {
  private final JdbcTemplate jdbc;
  private final DraftStore drafts;
  private final CredentialCipher cipher;
  TransferReader(JdbcTemplate jdbc,DraftStore drafts,CredentialCipher cipher){
    this.jdbc=jdbc;this.drafts=drafts;this.cipher=cipher;
  }
  private record Secret(String value,boolean revoked) {
    @Override public String toString(){return "[protected]";}
  }
  private String plain(String value){return value==null || value.isBlank()?null:cipher.decrypt(value);}
  private static void add(Map<String,Template> out,Preset p,boolean current) {
    var b=p.binding();
    var params=b==null?null:new PresetRules.Parameters(b.template(),b.provider(),p.sourceName(),b.models(),
        p.definition().fields(),b.choices(),p.definition().dimensions());
    out.putIfAbsent(p.code()+":"+p.version(),new Template(p.code(),p.version(),p.media(),current,p.archived(),params));
  }
  TransferData read(){
    Map<String,Template> templates=new TreeMap<>();
    for(var p:drafts.presets())if(p.binding()!=null)add(templates,p,true);
    List<Model> models=new ArrayList<>();
    record Export(UUID draft,int current,UUID release,Integer published,boolean enabled,boolean preferred,String media) {}
    var rows=jdbc.query("""
        select d.id,d.version,coalesce(i.id,v.id),coalesce(iv.draft_version,vv.draft_version),
          coalesce(i.enabled,v.enabled,false),coalesce(i.id=ic.default_id,v.id=vc.default_id,false),p.media
        from model_drafts d
        join model_presets p on (p.code,p.version)=(d.preset_code,d.preset_version)
        cross join image_catalog ic cross join video_catalog vc
        left join image_publications i on i.draft_id=d.id
        left join image_publication_versions iv on (iv.publication_id,iv.version)=(i.id,i.current_version)
        left join video_publications v on v.draft_id=d.id
        left join video_publication_versions vv on (vv.publication_id,vv.version)=(v.id,v.current_version)
        where v.archived_at is null and not exists(select from model_archives x where x.model_id=i.model_id)
        order by d.id
        """,(r,n)->new Export(r.getObject(1,UUID.class),r.getInt(2),r.getObject(3,UUID.class),
            r.getObject(4,Integer.class),r.getBoolean(5),r.getBoolean(6),r.getString(7)));
    for(var x:rows) {
      if(x.published()!=null) {
        var sale=drafts.version(x.draft(),x.published());
        add(templates,sale.preset(),false);
        models.add(model(sale,x.enabled(),x.preferred(),x.release(),x.media()));
      }
      if(!Objects.equals(x.published(),x.current())) {
        var draft=drafts.get(x.draft(),false,true);
        add(templates,draft.preset(),false);
        models.add(model(draft,false,false,null,x.media()));
      }
    }
    // An archived preset can still have bound drafts. Carry its head, including when
    // that draft references an older version, without exporting unrelated deletions.
    var referenced=new HashSet<String>();
    for(var model:models)referenced.add(model.code());
    for(var p:drafts.presets(true))if(p.binding()!=null && referenced.contains(p.code())){
      templates.remove(p.code()+":"+p.version());
      add(templates,p,true);
    }
    var tags=jdbc.query("""
        select display_name,model_code,provider_code,provider_name,provider_model_id,protocol,base_url,
            encrypted_api_key,timeout_ms,max_retries,status='active'
        from ai_tag_model_configs where coalesce(encrypted_api_key,'')<>'' order by model_code
        """,(r,n)->new AiTagModelConfigRequest(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
            r.getString(6),r.getString(7),plain(r.getString(8)),r.getInt(9),r.getInt(10),r.getBoolean(11),null));
    var tariff=jdbc.queryForObject("""
        select standard_2k_points,standard_4k_points,promo_2k_points,promo_4k_points,promo_starts_at,promo_ends_at
        from image_pricing_config where singleton
        """,(r,n)->new Tariff(r.getInt(1),r.getInt(2),r.getObject(3,Integer.class),r.getObject(4,Integer.class),
          r.getObject(5,OffsetDateTime.class),r.getObject(6,OffsetDateTime.class)));
    return new TransferData(new ArrayList<>(templates.values()),models,legacy(),tags,tariff);
  }

  private Model model(Document doc,boolean enabled,boolean preferred,UUID id,String media) {
    var secrets=new HashMap<String,Secret>();
    jdbc.query(id==null ? """
        select role,encrypted_secret,false from model_draft_credentials where draft_id=?
        """ : "video".equals(media)? """
        select n.role,n.encrypted_secret,n.revoked_at is not null from video_publications v
          join video_publication_nodes n on (n.publication_id,n.version)=(v.id,v.current_version) where v.id=?
        """ : """
        select n.role,k.encrypted_secret,k.status<>'active' from image_publications i
          join image_publication_nodes n on (n.publication_id,n.version)=(i.id,i.current_version)
          join provider_credentials k on k.id=n.credential_id where i.id=?
        """,r->{secrets.put(r.getString(1),new Secret(plain(r.getString(2)),r.getBoolean(3)));},id==null?doc.id():id);
    var primary=secrets.getOrDefault("primary",new Secret(null,false));
    var backup=secrets.getOrDefault("backup",new Secret(null,false));
    return new Model(doc.id(),id==null?"草稿":"发布",doc.preset().code(),doc.preset().version(),
        enabled,preferred,drafts.approved(doc),doc.config(),doc.pricing(),primary.value(),backup.value(),primary.revoked(),backup.revoked());
  }

  private List<Legacy> legacy(){
    record Meta(UUID id,UUID published,boolean enabled,boolean preferred,String code,String name,String model,
                boolean reference,ProviderRequest provider,String saleName,String saleModel,boolean saleReference) {}
    var infos=jdbc.query("""
        select m.id,a.id,a.enabled,coalesce(a.id=ic.default_id,false),m.code,m.display_name,m.provider_model_id,
          coalesce((m.capabilities->>'referenceImage')::boolean,false),p.code,p.name,p.protocol,
          v.display_name,v.provider_model_id,v.reference_image
        from models m join model_providers p on p.id=m.provider_id cross join image_catalog ic
        left join image_publications a on a.model_id=m.id
        left join image_publication_versions v on (v.publication_id,v.version)=(a.id,a.current_version)
        where a.draft_id is null and not exists(select from model_archives x where x.model_id=m.id)
          and exists(select from model_endpoints e where e.model_id=m.id)
        order by m.code
        """,(r,n)->new Meta(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getBoolean(3),r.getBoolean(4),
        r.getString(5),r.getString(6),r.getString(7),r.getBoolean(8),new ProviderRequest(r.getString(9),r.getString(10),
        r.getString(11)),r.getString(12),r.getString(13),r.getBoolean(14)));
    var result=new ArrayList<Legacy>();
    for(var meta:infos) {
      Legacy published=null;
      for(boolean live:List.of(true,false)){
        if(live && meta.published()==null)continue;
        var nodes=new HashMap<String,NodeRequest>();
        var revoked=new HashSet<String>();
        jdbc.query(live ? """
            select n.role,e.node_name,n.protocol,n.base_url,k.encrypted_secret,n.timeout_ms,n.max_retries,k.status
            from image_publications a join image_publication_nodes n on (n.publication_id,n.version)=(a.id,a.current_version)
            join model_endpoints e on e.id=n.endpoint_id join provider_credentials k on k.id=n.credential_id where a.id=?
            """:"""
            select e.role,e.node_name,e.protocol,e.base_url,k.encrypted_secret,e.timeout_ms,e.max_retries,k.status
            from model_endpoints e join provider_credentials k on k.id=e.credential_id where e.model_id=?
            """,r->{
          String role=r.getString(1);
          nodes.put(role,new NodeRequest(r.getString(2),r.getString(3),r.getString(4),plain(r.getString(5)),r.getInt(6),r.getInt(7)));
          if(!"active".equals(r.getString(8)))revoked.add(role);
        },live?meta.published():meta.id());
        var config=new ConfigurationRequest(meta.code(),meta.provider(),live?meta.saleName():meta.name(),
            live?meta.saleModel():meta.model(),live?meta.saleReference():meta.reference(),meta.enabled(),
            nodes.get("primary"),nodes.get("backup"));
        if(!live && published!=null && published.config().equals(config))continue;
        var row=new Legacy(live?"发布":"草稿",live&&meta.preferred(),config,revoked.contains("primary"),revoked.contains("backup"));
        result.add(row);
        if(live)published=row;
      }
    }
    return result;
  }
}
