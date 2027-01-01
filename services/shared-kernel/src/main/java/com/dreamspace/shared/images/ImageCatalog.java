package com.dreamspace.shared.images;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.dreamspace.shared.images.ModelDraft.*;

/** The public directory is a projection; callers never see provider configuration or draft keys. */
public final class ImageCatalog {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  public ImageCatalog(JdbcTemplate jdbc,ObjectMapper json) {
    this.jdbc=jdbc;
    this.json=json;
  }

  public record Directory(long revision, UUID defaultId, UUID legacyId) {}
  public record Offer(UUID id,int version,long saleRevision,boolean enabled,UUID modelId,
                      UUID draftId,Integer draftVersion,String name,String adapter,boolean reference,
                      Config config,Pricing prices,boolean routable,int maxPromptLength) {
    public boolean legacy() { return "gpt_image_2".equals(adapter); }
    public boolean available() { return enabled && routable; }
    public String token() { return version+":"+saleRevision; }
    public boolean supports(String mode) {
      if (legacy()) return "text".equals(mode) || "reference".equals(mode) && reference;
      return config.modes().stream().anyMatch(m -> m.id().equals(mode));
    }
    public ImageProfile profile() { return ImageProfile.of(adapter); }
    private ReferencePolicy policy() {
      if (legacy()) return ReferencePolicy.legacy();
      var mode=config.modes().stream().filter(m -> m.id().equals("reference")).findFirst().orElseThrow();
      return ReferencePolicy.of(adapter,mode);
    }
    public int maxReferences() { return reference?policy().maxReferences():0; }
    public int maxBytes() { return reference?policy().maxBytes():0; }
    public int totalBytes() { return reference?policy().totalBytes():0; }
    public List<String> formats() { return reference?policy().formats():List.of(); }
    public boolean allowsFile(String mime,int width,int height,long bytes) {
      return reference && policy().allowsFile(mime,width,height,bytes);
    }
  }

  public Directory directory(boolean write) {
    return jdbc.queryForObject("select revision,default_id,legacy_id from image_catalog where singleton"+
        (write?" for update":""),(rs,n)->new Directory(rs.getLong(1),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class)));
  }

  private static final String SELECT = """
      select a.id,a.model_id,a.current_version,a.sale_revision,a.enabled,a.draft_id,v.draft_version,
             v.display_name,v.sort_order,v.adapter,v.provider_model_id,v.reference_image,d.dimensions,d.promo_start,d.promo_end,
             (select jsonb_agg(jsonb_build_object('spec',r.spec,'unit',r.unit,'points',r.points,'promo',r.promo)
                  order by r.spec) from model_draft_prices r
                  where r.draft_id=v.draft_id and r.version=v.draft_version) price_rows,
             d.configuration - array['primary','backup','provider','modelId','protocol'] as options,
             (m.status='active' and p.status='active' and exists(
                 select 1 from image_publication_nodes n
                 where n.publication_id=a.id and n.version=a.current_version and n.role='primary')
              and not exists (
                 select 1 from image_publication_nodes n
                 join provider_credentials k on k.id=n.credential_id
                 where n.publication_id=a.id and n.version=a.current_version
                 and (k.status<>'active' or k.encrypted_secret=''))) as routable
      from image_publications a
      join models m on m.id=a.model_id and not exists (select from model_archives x where x.model_id=m.id)
      join image_publication_versions v on v.publication_id=a.id and v.version=a.current_version
      join model_providers p on p.code=v.provider_code
      left join model_draft_versions d on d.draft_id=v.draft_id and d.version=v.draft_version
      """;

  public List<Offer> offers(boolean includeDisabled) {
    return jdbc.query(SELECT+(includeDisabled?"":" where a.enabled")+" order by v.sort_order,a.id",this::offer);
  }

  public record Page(List<Offer> items,int total) {}

  /** Under one read snapshot, search before loading the current page's configurations and tariffs. */
  public Page page(String text,UUID defaultId,int offset,int limit) {
    String filter=" from ("+SELECT+" where a.enabled) active where routable and "
        +"(strpos(lower(display_name),lower(?))>0 or strpos(lower(options->>'englishName'),lower(?))>0)";
    int count=jdbc.queryForObject("select count(*)"+filter,Integer.class,text,text);
    if (offset>=count) return new Page(List.of(),count);
    var items=jdbc.query("select *"+filter+" order by (id=?) desc,sort_order,id limit ? offset ?",
        this::offer,text,text,defaultId,limit,offset);
    return new Page(items,count);
  }

  public Optional<Offer> find(UUID id,boolean lock) {
    return jdbc.query(SELECT+" where a.id=?"+(lock?" for share of a":""),this::offer,id).stream().findFirst();
  }

  private Offer offer(ResultSet rs,int n) throws SQLException {
    UUID draft=rs.getObject("draft_id",UUID.class);
    Integer version=rs.getObject("draft_version",Integer.class);
    Config options=null;
    Pricing pricing=null;
    if (draft!=null) {
      List<Price> rows;
      try {
        options=json.readValue(rs.getString("options"),Config.class);
        rows=List.of(json.readValue(rs.getString("price_rows"),Price[].class));
      }
      catch (JsonProcessingException e) { throw new IllegalStateException("Invalid published image options",e); }
      pricing=new Pricing(Arrays.asList((String[])rs.getArray("dimensions").getArray()),rows,
          rs.getObject("promo_start",OffsetDateTime.class),rs.getObject("promo_end",OffsetDateTime.class));
    }
    String adapter=rs.getString("adapter");
    int limit=ImageProfile.isZImageRelay(adapter,rs.getString("provider_model_id"))?800:ImageProfile.DEFAULT_PROMPT_LENGTH;
    return new Offer(rs.getObject("id",UUID.class),rs.getInt("current_version"),rs.getLong("sale_revision"),
        rs.getBoolean("enabled"),rs.getObject("model_id",UUID.class),draft,version,rs.getString("display_name"),
        adapter,rs.getBoolean("reference_image"),options,pricing,rs.getBoolean("routable"),limit);
  }
}
