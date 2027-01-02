package com.dreamspace.shared.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.dreamspace.shared.images.ModelDraft.*;
import com.dreamspace.shared.credits.PricingWindow;

/** Read only immutable, signed draft versions. No connection fields leave the publication boundary. */
public final class VideoCatalog {
  public record Directory(long revision, UUID defaultId) {}
  public record Offer(UUID id,int version,long saleRevision,boolean enabled,UUID draftId,
                      int draftVersion,int head,String protocol,Config config,Pricing prices,
                      boolean backup,boolean routable,int inFlight,VideoMaterials materials) {
    public String token() { return version+":"+saleRevision; }
    public int minimum(Instant now) { return minimumTotal(prices,now); }
  }

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  public VideoCatalog(JdbcTemplate jdbc,ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

  public static int minimumTotal(Pricing pricing,Instant now) {
    boolean promo=PricingWindow.active(pricing.promoStart(),pricing.promoEnd(),now);
    return pricing.rows().stream().mapToInt(r->{
      int points=promo && r.promo()!=null?r.promo():r.points();
      if ("clip".equals(r.unit())) return points;
      return Arrays.stream(r.spec().split("\\|")).filter(s->s.startsWith("duration="))
          .mapToInt(s->Integer.parseInt(s.substring(9))*points).findFirst().orElse(0);
    }).min().orElse(0);
  }

  public Directory directory(boolean lock) {
    return jdbc.queryForObject("select revision,default_id from video_catalog where singleton"+(lock?" for update":""),
        (r,n)->new Directory(r.getLong(1),r.getObject(2,UUID.class)));
  }

  public boolean ready() {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select from video_worker_capabilities where ready and checked_at > now()-interval '90 seconds')
        """,Boolean.class));
  }

  public List<Offer> list() { return read(" order by (d.configuration->>'sortOrder')::int,a.id"); }
  public Optional<Offer> find(UUID id,boolean lock) {
    return read(" where a.id=?"+(lock?" for share of a":""),id).stream().findFirst();
  }

  private List<Offer> read(String where,Object... params) {
    return jdbc.query("""
      select a.id,a.current_version,a.sale_revision,a.enabled,a.draft_id,v.draft_version,h.version,v.protocol,
        d.configuration-array['primary','backup','provider','modelId','protocol'] as options,
        array_to_json(d.dimensions),d.promo_start,d.promo_end,
        (select jsonb_agg(jsonb_build_object('spec',r.spec,'unit',r.unit,'points',r.points,'promo',r.promo)
          order by r.spec) from model_draft_prices r where (r.draft_id,r.version)=(v.draft_id,v.draft_version)),
        exists(select from video_publication_nodes n where (n.publication_id,n.version)=(a.id,v.version) and n.role='backup'),
        exists(select from video_publication_nodes n where (n.publication_id,n.version)=(a.id,v.version)
          and n.role='primary' and n.revoked_at is null) and d.price_approved_by is not null and d.missing_count=0,
        (select count(*) from generation_tasks t where t.video_publication_id=a.id
          and t.status in ('queued','running','reviewing','reconciliation_required')),
        case when p.binding is not null then p.binding->'models'->>'text'
          when p.code in ('V13','V14') and p.version=1 then d.configuration->>'modelId' end
      from video_publications a join video_publication_versions v on (v.publication_id,v.version)=(a.id,a.current_version)
      join model_draft_versions d on (d.draft_id,d.version)=(v.draft_id,v.draft_version)
      join model_drafts h on h.id=a.draft_id and a.archived_at is null
      join model_presets p on (p.code,p.version)=(h.preset_code,h.preset_version)
      """+where,(r,n)->{
        try {
          return new Offer(r.getObject(1,UUID.class),r.getInt(2),r.getLong(3),r.getBoolean(4),r.getObject(5,UUID.class),
              r.getInt(6),r.getInt(7),r.getString(8),json.readValue(r.getString(9),Config.class),
              new Pricing(List.of(json.readValue(r.getString(10),String[].class)),List.of(json.readValue(r.getString(13),Price[].class)),
                  r.getObject(11,OffsetDateTime.class),r.getObject(12,OffsetDateTime.class)),
              r.getBoolean(14),r.getBoolean(15),r.getInt(16),VideoMaterials.of(r.getString(8),r.getString(17)));
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex) {
          throw new IllegalStateException("Invalid video model version");
        }
      },params);
  }
}
