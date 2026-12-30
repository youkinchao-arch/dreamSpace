package com.dreamspace.admin.entitlement;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.HexFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/entitlements")
public class EntitlementAdminController {
  private final JdbcTemplate jdbc; private final SecureRandom random = new SecureRandom(); private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
  public EntitlementAdminController(JdbcTemplate jdbc) { this.jdbc=jdbc; }

  @GetMapping("/plans")
  public List<Map<String,Object>> plans() { return jdbc.queryForList("""
      select p.code,p.name,pv.id version_id,pv.version,pv.price_cents,pv.grant_points,pv.status,pv.expires_at
      from plans p join plan_versions pv on pv.plan_id=p.id order by p.code,pv.version desc
      """); }

  @GetMapping("/codes/batches")
  public List<Map<String,Object>> batches() {
    return jdbc.queryForList("""
      select rb.id batch_id, rb.batch_no, rb.quantity, rb.created_at,
             p.code plan_code, p.name plan_name, pv.version, pv.grant_points,
             count(rc.id) filter (where rc.status='available') available_count,
             count(rc.id) filter (where rc.status='allocated') allocated_count,
             count(rc.id) filter (where rc.status='redeemed') redeemed_count,
             count(rc.id) filter (where rc.status='void') void_count
      from redemption_batches rb
      join plan_versions pv on pv.id=rb.plan_version_id
      join plans p on p.id=pv.plan_id
      left join redemption_codes rc on rc.batch_id=rb.id
      group by rb.id, rb.batch_no, rb.quantity, rb.created_at, p.code, p.name, pv.version, pv.grant_points
      order by rb.created_at desc
      """);
  }

  @GetMapping("/codes/batches/{batchId}")
  public List<Map<String,Object>> batchDetails(@PathVariable UUID batchId) {
    return jdbc.queryForList("""
      select rc.id, rc.status, rc.external_order_no, rc.allocated_at, rc.redeemed_at,
             u.email as redeemed_email, rr.user_id as redeemed_user_id,
             case when rc.status='available' then 'DS-********' else 'DS-********' end as code_mask
      from redemption_codes rc
      left join redemption_records rr on rr.code_id=rc.id
      left join users u on u.id=rr.user_id
      where rc.batch_id=? order by rc.id
      """, batchId);
  }

  @PatchMapping("/plans/{versionId}") @Transactional
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updatePlan(@PathVariable UUID versionId, @RequestBody PlanUpdate req) {
    if (req == null || req.priceCents() == null || req.grantPoints() == null || req.status() == null) throw bad("套餐参数不完整");
    if (!Set.of("draft","published","off_shelf").contains(req.status()) || req.priceCents() <= 0 || req.grantPoints() <= 0) throw bad("套餐参数无效");
    var versions = jdbc.queryForList("select price_cents,grant_points from plan_versions where id=? for update", versionId);
    if (versions.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"套餐版本不存在");
    var previous = versions.getFirst();
    // Existing versions are purchase evidence, including codes not yet redeemed.
    if (((Number)previous.get("price_cents")).intValue() != req.priceCents()
        || ((Number)previous.get("grant_points")).intValue() != req.grantPoints())
      throw bad("已有版本的价格与点数不可修改，请通过新版本变更");
    int changed=jdbc.update("update plan_versions set status=?,published_at=case when ?='published' then coalesce(published_at,now()) else published_at end where id=?", req.status(),req.status(),versionId);
    if(changed!=1) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"套餐版本不存在");
  }

  @PostMapping("/plans") @Transactional
  public Map<String,Object> createPlanVersion(@RequestBody PlanCreate req) {
    if (req == null || req.planCode()==null || req.version()==null || req.priceCents()==null || req.grantPoints()==null
        || req.version()<1 || req.priceCents()<=0 || req.grantPoints()<=0)
      throw bad("套餐版本参数无效");
    var plans = jdbc.queryForList("select id,name from plans where code=? for update", req.planCode().trim());
    if (plans.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"套餐不存在");
    UUID planId=(UUID)plans.getFirst().get("id");
    var existing=jdbc.queryForList("select id from plan_versions where plan_id=? and version=?",planId,req.version());
    if (!existing.isEmpty()) throw bad("套餐版本号已存在");
    if ("published".equals(req.status())) {
      var published=jdbc.queryForList("select id from plan_versions where plan_id=? and status='published'",planId);
      if (!published.isEmpty()) throw bad("同一套餐已有上架版本，请先下架原版本");
    }
    UUID id=jdbc.queryForObject("insert into plan_versions(plan_id,version,price_cents,grant_points,status,published_at,expires_at) values(?,?,?,?,?,case when ?='published' then now() end,TIMESTAMPTZ '2099-12-31 23:59:59+08') returning id",UUID.class,planId,req.version(),req.priceCents(),req.grantPoints(),req.status(),req.status());
    return Map.of("versionId",id,"planCode",req.planCode().trim(),"version",req.version());
  }

  @PostMapping("/codes/batches") @Transactional
  public BatchResult generate(@RequestBody GenerateRequest req) {
    if(req==null||req.planVersionId()==null||req.quantity()==null||req.quantity()<1||req.quantity()>100000) throw bad("兑换码生成参数无效");
    var published = jdbc.queryForList("select id from plan_versions where id=? and status='published'", req.planVersionId());
    if (published.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"可用套餐版本不存在或未上架");
    String batchNo="B"+System.currentTimeMillis()+""+random.nextInt(1000);
    UUID batch=jdbc.queryForObject("insert into redemption_batches(plan_version_id,batch_no,quantity) values(?,?,?) returning id",UUID.class,req.planVersionId(),batchNo,req.quantity());
    List<String> codes=new ArrayList<>(req.quantity());
    for(int i=0;i<req.quantity();i++){String code=randomCode();codes.add(code);jdbc.update("insert into redemption_codes(batch_id,plan_version_id,code_fingerprint,code_slow_hash) values(?,?,?,?)",batch,req.planVersionId(),fingerprint(code),bcrypt.encode(code));}
    return new BatchResult(batch,batchNo,codes);
  }

  /** Internal/manual sales fallback while the external shop integration is paused. */
  @PostMapping("/codes/manual-orders") @Transactional
  public Map<String,Object> manualOrder(@RequestBody ManualOrderRequest req) {
    if (req == null || req.externalOrderNo()==null || req.externalOrderNo().isBlank() || req.planVersionId()==null)
      throw bad("人工订单参数不完整");
    String order = req.externalOrderNo().trim();
    if (jdbc.queryForList("select id from redemption_codes where external_order_no=?", order).size() > 0)
      throw bad("订单号已分配兑换码");
    var rows = jdbc.queryForList("select id from redemption_codes where plan_version_id=? and status='available' order by id for update skip locked limit 1", req.planVersionId());
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT,"该套餐暂无可分配兑换码");
    UUID codeId=(UUID)rows.getFirst().get("id");
    int changed=jdbc.update("update redemption_codes set status='allocated',external_order_no=?,allocated_at=now() where id=? and status='available'",order,codeId);
    if(changed!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"兑换码并发分配失败，请重试");
    return Map.of("externalOrderNo",order,"codeId",codeId,"status","allocated");
  }
  private String randomCode(){byte[] b=new byte[12];random.nextBytes(b);return "DS-"+HexFormat.of().formatHex(b).toUpperCase(Locale.ROOT);}
  static String fingerprint(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
  private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);}
  public record PlanUpdate(Integer priceCents,Integer grantPoints,String status){}
  public record PlanCreate(String planCode,Integer version,Integer priceCents,Integer grantPoints,String status){}
  public record GenerateRequest(UUID planVersionId,Integer quantity,String remark){}
  public record ManualOrderRequest(String externalOrderNo, UUID planVersionId, String reason){}
  public record BatchResult(UUID batchId,String batchNo,List<String> codes){}
}
