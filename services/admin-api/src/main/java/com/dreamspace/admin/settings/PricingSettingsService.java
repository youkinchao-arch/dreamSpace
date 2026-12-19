package com.dreamspace.admin.settings;

import com.dreamspace.shared.credits.PricingWindow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PricingSettingsService {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  public PricingSettingsService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

  @Transactional(readOnly=true)
  public Settings get(String type) { return read(type, false); }

  private Settings read(String type, boolean lock) {
    String table=table(type);
    Map<String,Object> row=jdbc.queryForMap("select * from "+table+" where singleton=true"+(lock?" for update":""));
    boolean image=type.equals("image");
    Integer standard2k=image?number(row,"standard_2k_points"):null, standard4k=image?number(row,"standard_4k_points"):null;
    Integer promo2k=image?number(row,"promo_2k_points"):null, promo4k=image?number(row,"promo_4k_points"):null;
    Integer standardSecond=image?null:number(row,"standard_per_second"), promoSecond=image?null:number(row,"promo_per_second");
    OffsetDateTime start=time(row,"promo_starts_at"), end=time(row,"promo_ends_at");
    boolean configured=image||standardSecond!=null;
    boolean complete=image?promo2k!=null&&promo4k!=null:promoSecond!=null;
    boolean active=complete&&PricingWindow.active(start,end,Instant.now());
    Map<String,Integer> effective=image?Map.of("2K",active?promo2k:standard2k,"4K",active?promo4k:standard4k)
        :configured?Map.of("second",active?promoSecond:standardSecond):Map.of();
    String status=!configured?"unconfigured":active?"promotion":complete&&start!=null&&Instant.now().isBefore(start.toInstant())?"scheduled":"standard";
    return new Settings(type,image?"image":"second",image,((Number)row.get("revision")).longValue(),
        standard2k,standard4k,promo2k,promo4k,standardSecond,promoSecond,start,end,effective,status,
        Objects.toString(row.get("updated_by"),""),time(row,"updated_at"));
  }

  @Transactional
  public Settings save(String type, Input input, String actor) {
    table(type); validate(type,input);
    Settings before=read(type,true);
    // Retrying the same save after a lost response must not add a revision or audit row.
    if (same(before,input)) return before;
    if (input.version()!=before.version()) throw new ResponseStatusException(HttpStatus.CONFLICT,"资费已被其他管理员修改，请重新加载后再保存");
    if(type.equals("image")) jdbc.update("""
        update image_pricing_config set standard_2k_points=?,standard_4k_points=?,promo_2k_points=?,promo_4k_points=?,
        promo_starts_at=?,promo_ends_at=?,revision=revision+1,updated_by=?,updated_at=now() where singleton=true
        """,input.standard2k(),input.standard4k(),input.promo2k(),input.promo4k(),input.promoStartsAt(),input.promoEndsAt(),actor);
    else jdbc.update("""
        update video_pricing_config set standard_per_second=?,promo_per_second=?,promo_starts_at=?,promo_ends_at=?,
        revision=revision+1,updated_by=?,updated_at=now() where singleton=true
        """,input.standardPerSecond(),input.promoPerSecond(),input.promoStartsAt(),input.promoEndsAt(),actor);
    Settings after=read(type,false);
    jdbc.update("insert into pricing_configuration_audits(media_type,changed_by,before_state,after_state) values(?,?,cast(? as jsonb),cast(? as jsonb))",
        type,actor,encode(before),encode(after));
    return after;
  }

  private void validate(String type, Input r) {
    if(r==null||r.version()==null||r.version()<0) throw bad("缺少资费版本，请重新加载配置");
    boolean image=type.equals("image");
    if(image) {
      positive(r.standard2k()); positive(r.standard4k());
      if(r.standardPerSecond()!=null||r.promoPerSecond()!=null) throw bad("图片资费不能包含视频价格");
    } else {
      positive(r.standardPerSecond());
      if(r.standard2k()!=null||r.standard4k()!=null||r.promo2k()!=null||r.promo4k()!=null) throw bad("视频资费不能包含图片价格");
    }
    boolean any=r.promo2k()!=null||r.promo4k()!=null||r.promoPerSecond()!=null||r.promoStartsAt()!=null||r.promoEndsAt()!=null;
    if(any) {
      if(image) { positive(r.promo2k()); positive(r.promo4k()); } else positive(r.promoPerSecond());
      if(r.promoStartsAt()==null||r.promoEndsAt()==null||!r.promoEndsAt().isAfter(r.promoStartsAt())) throw bad("请填写完整活动价格及有效起止时间");
    }
  }
  private static void positive(Integer value) { if(value==null||value<1||value>1000000) throw bad("资费必须为 1 至 1000000 的整数点数"); }
  private static boolean same(Settings s,Input r) {
    return Objects.equals(s.standard2k(),r.standard2k())&&Objects.equals(s.standard4k(),r.standard4k())
        &&Objects.equals(s.promo2k(),r.promo2k())&&Objects.equals(s.promo4k(),r.promo4k())
        &&Objects.equals(s.standardPerSecond(),r.standardPerSecond())&&Objects.equals(s.promoPerSecond(),r.promoPerSecond())
        &&sameTime(s.promoStartsAt(),r.promoStartsAt())&&sameTime(s.promoEndsAt(),r.promoEndsAt());
  }
  private static boolean sameTime(OffsetDateTime a,OffsetDateTime b) { return a==null?b==null:b!=null&&a.toInstant().equals(b.toInstant()); }
  private String encode(Object value) { try { return json.writeValueAsString(value); } catch(JsonProcessingException e) { throw new IllegalStateException("Unable to record pricing audit",e); } }
  private static String table(String type) { return switch(type) {case "image"->"image_pricing_config";case "video"->"video_pricing_config";default->throw bad("不支持的资费类型");}; }
  private static Integer number(Map<String,Object> row,String key) { return row.get(key)==null?null:((Number)row.get(key)).intValue(); }
  private static OffsetDateTime time(Map<String,Object> row,String key) { Object value=row.get(key); return value==null?null:value instanceof OffsetDateTime t?t:((java.sql.Timestamp)value).toInstant().atOffset(java.time.ZoneOffset.UTC); }
  private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
  public record Input(@JsonDeserialize(using=PricingIntegerDeserializer.Revision.class) Long version,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer standard2k,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer standard4k,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer promo2k,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer promo4k,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer standardPerSecond,
      @JsonDeserialize(using=PricingIntegerDeserializer.class) Integer promoPerSecond,
      OffsetDateTime promoStartsAt,OffsetDateTime promoEndsAt) {}
  public record Settings(String type,String unit,boolean billingAvailable,long version,Integer standard2k,Integer standard4k,
      Integer promo2k,Integer promo4k,Integer standardPerSecond,Integer promoPerSecond,OffsetDateTime promoStartsAt,
      OffsetDateTime promoEndsAt,Map<String,Integer> effectivePoints,String status,String updatedBy,OffsetDateTime updatedAt) {}
}
