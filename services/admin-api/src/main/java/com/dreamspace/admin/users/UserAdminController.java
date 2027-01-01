package com.dreamspace.admin.users;

import java.util.*;
import com.dreamspace.admin.generation.TaskSpecProjection;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Objects;

@RestController
@RequestMapping("/api/admin/users")
public class UserAdminController {
  private final JdbcTemplate jdbc; private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
  public UserAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }
  @GetMapping public List<Map<String,Object>> list(@RequestParam(required=false) String q, @RequestParam(required=false) String status) {
    String term=q==null?"":q.trim(), st=status==null?"":status.trim();
    return jdbc.queryForList("select u.id,u.email,u.nickname,u.status,u.banned_until,u.created_at,u.updated_at,coalesce(ca.available_points,0) available_points,coalesce(ca.frozen_points,0) frozen_points,(select count(*) from generation_tasks gt where gt.user_id=u.id) generation_count from users u left join credit_accounts ca on ca.user_id=u.id where (?='' or lower(u.email) like lower(?) or coalesce(u.nickname,'') ilike ? or cast(u.id as text) like ?) and (?='' or u.status=?) order by u.created_at desc",term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st);
  }

  /** Paginated user inventory used by the admin console. */
  @GetMapping("/page") public Map<String,Object> page(
      @RequestParam(required=false) String q, @RequestParam(required=false) String status,
      @RequestParam(required=false) String from, @RequestParam(required=false) String to,
      @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize,
      @RequestParam(defaultValue="created_at") String sort, @RequestParam(defaultValue="desc") String direction) {
    if (page < 1 || pageSize < 1 || pageSize > 100) throw bad("分页参数无效");
    validateDateRange(from,to);
    String orderColumn = switch (sort == null ? "created_at" : sort) {
      case "email" -> "u.email";
      case "status" -> "u.status";
      case "available_points" -> "ca.available_points";
      case "generation_count" -> "generation_count";
      case "approved_image_count" -> "approved_image_count";
      default -> "u.created_at";
    };
    String orderDirection = "asc".equalsIgnoreCase(direction) ? "asc" : "desc";
    String term=q==null?"":q.trim(), st=status==null?"":status.trim();
    long offset=(long)(page-1)*pageSize;
    String filter="(?='' or lower(u.email) like lower(?) or coalesce(u.nickname,'') ilike ? or cast(u.id as text) like ?) and (?='' or u.status=?) and (?='' or u.created_at>=?::date) and (?='' or u.created_at<(?::date + interval '1 day'))";
    String select="""
      select u.id,u.email,u.nickname,u.status,u.banned_until,u.created_at,u.updated_at,
             coalesce(ca.available_points,0) available_points,coalesce(ca.frozen_points,0) frozen_points,
             (select count(*) from generation_tasks gt where gt.user_id=u.id and coalesce(gt.deleted_at, null) is null) generation_count,
             (select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='image') approved_image_count,(select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') approved_clip_count,(select coalesce(sum(round(ga.duration_ms/1000.0)),0) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') video_seconds,
             (select max(gt3.created_at) from generation_tasks gt3 where gt3.user_id=u.id) last_generation_at
      from users u left join credit_accounts ca on ca.user_id=u.id
      where """ + filter + " order by " + orderColumn + " " + orderDirection + ", u.id " + orderDirection + " limit ? offset ?";
    List<Map<String,Object>> items=jdbc.queryForList(select,term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to,pageSize,offset);
    long total=count("select count(*) from users u where "+filter,term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to);
    return Map.of("items",items,"total",total,"page",page,"pageSize",pageSize,"sort",sort,"direction",orderDirection,"query",term,"status",st,"from",from==null?"":from,"to",to==null?"":to);
  }

  @GetMapping("/summary") public Map<String,Object> summary(@RequestParam(required=false) String q, @RequestParam(required=false) String status,
      @RequestParam(required=false) String from, @RequestParam(required=false) String to) {
    validateDateRange(from,to);
    String term=q==null?"":q.trim(), st=status==null?"":status.trim();
    String filter="(?='' or lower(u.email) like lower(?) or coalesce(u.nickname,'') ilike ? or cast(u.id as text) like ?) and (?='' or u.status=?) and (?='' or u.created_at>=?::date) and (?='' or u.created_at<(?::date + interval '1 day'))";
    String generationFilter=filter.replace("u.","ux.");
    String imageFilter=filter.replace("u.","ux2.");
    String sql="select count(*) total_users, count(*) filter (where u.status='active') active_users, "
      + "count(*) filter (where u.status='banned') banned_users, count(*) filter (where u.status='disabled') disabled_users, "
      + "coalesce(sum(ca.available_points),0) available_points, coalesce(sum(ca.frozen_points),0) frozen_points, "
      + "(select count(*) from generation_tasks gt join users ux on ux.id=gt.user_id where " + generationFilter + ") generation_count, "
      + "coalesce(max(assets.approved_image_count),0) approved_image_count,coalesce(max(assets.approved_clip_count),0) approved_clip_count,coalesce(max(assets.video_seconds),0) video_seconds "
      + "from (select count(*) filter(where ga.media_type='image') approved_image_count,"
      + "count(*) filter(where ga.media_type='video') approved_clip_count,"
      + "coalesce(sum(round(ga.duration_ms/1000.0)) filter(where ga.media_type='video'),0) video_seconds "
      + "from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id join users ux2 on ux2.id=gt2.user_id "
      + "where ga.review_status='approved' and " + imageFilter + ") assets cross join users u left join credit_accounts ca on ca.user_id=u.id where " + filter;
    return jdbc.queryForMap(sql,
      term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to,
      term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to,
      term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to);
  }

  /** Bounded UTF-8 CSV export using the same filter semantics as the paginated list. */
  @GetMapping(value = "/export", produces = "text/csv")
  public ResponseEntity<byte[]> export(@RequestParam(required=false) String q, @RequestParam(required=false) String status,
      @RequestParam(required=false) String from, @RequestParam(required=false) String to,
      @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
    if (page < 1 || pageSize < 1 || pageSize > 10000) throw bad("导出范围无效");
    validateDateRange(from,to);
    String term=q==null?"":q.trim(), st=status==null?"":status.trim();
    long offset=(long)(page-1)*pageSize;
    String filter="(?='' or lower(u.email) like lower(?) or coalesce(u.nickname,'') ilike ? or cast(u.id as text) like ?) and (?='' or u.status=?) and (?='' or u.created_at>=?::date) and (?='' or u.created_at<(?::date + interval '1 day'))";
    List<Map<String,Object>> rows=jdbc.queryForList("""
      select u.id,u.email,u.status,u.created_at,coalesce(ca.available_points,0) available_points,
             coalesce(ca.frozen_points,0) frozen_points,
             (select count(*) from generation_tasks gt where gt.user_id=u.id and coalesce(gt.deleted_at,null) is null) generation_count,
             (select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='image') approved_image_count,(select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') approved_clip_count,(select coalesce(sum(round(ga.duration_ms/1000.0)),0) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') video_seconds
      from users u left join credit_accounts ca on ca.user_id=u.id
      where """ + filter + " order by u.created_at desc,u.id desc limit ? offset ?",
      term,"%"+term+"%","%"+term+"%","%"+term+"%",st,st,from==null?"":from,from==null?"":from,to==null?"":to,to==null?"":to,pageSize,offset);
    StringBuilder csv=new StringBuilder("\ufeff用户ID,邮箱,状态,可用点数,冻结点数,任务数,审核通过图片,审核通过视频,视频秒数,注册时间\n");
    for (Map<String,Object> row : rows) {
      csv.append(csvValue(row.get("id"))).append(',').append(csvValue(row.get("email"))).append(',')
          .append(csvValue(row.get("status"))).append(',').append(csvValue(row.get("available_points"))).append(',')
          .append(csvValue(row.get("frozen_points"))).append(',').append(csvValue(row.get("generation_count"))).append(',')
          .append(csvValue(row.get("approved_image_count"))).append(',').append(csvValue(row.get("approved_clip_count"))).append(',')
          .append(csvValue(row.get("video_seconds"))).append(',').append(csvValue(row.get("created_at"))).append('\n');
    }
    return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename*=UTF-8''dream-space-users.csv")
        .contentType(new MediaType("text","csv",java.nio.charset.StandardCharsets.UTF_8)).body(csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @GetMapping("/{id}") public Map<String,Object> get(@PathVariable UUID id){ return detail(id); }

  @GetMapping("/{id}/recharge-result") public Map<String,Object> rechargeResult(@PathVariable UUID id,
      @RequestParam String idempotencyKey) {
    ensure(id); if (idempotencyKey == null || idempotencyKey.isBlank()) throw bad("缺少幂等键");
    String key="admin-recharge:"+id+":"+idempotencyKey.trim();
    List<Map<String,Object>> rows=jdbc.queryForList("select id,points,note,created_by,created_at from credit_transactions where user_id=? and idempotency_key=?",id,key);
    if (rows.isEmpty()) return Map.of("status","not_found","idempotencyKey",idempotencyKey.trim());
    Map<String,Object> row=new LinkedHashMap<>(rows.getFirst()); row.put("status","succeeded"); row.put("idempotencyKey",idempotencyKey.trim()); return row;
  }

  @GetMapping("/{id}/credit-history/page") public Map<String,Object> creditHistoryPage(
      @PathVariable UUID id, @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
    ensure(id); if(page<1||pageSize<1||pageSize>100) throw bad("分页参数无效");
    long offset=(long)(page-1)*pageSize;
    List<Map<String,Object>> items=jdbc.queryForList("select id,type,points,note,created_by,created_at,task_id from credit_transactions where user_id=? order by created_at desc,id desc limit ? offset ?",id,pageSize,offset);
    long total=jdbc.queryForObject("select count(*) from credit_transactions where user_id=?",Long.class,id);
    return Map.of("items",items,"total",total,"page",page,"pageSize",pageSize);
  }

  @GetMapping("/{id}/tasks") public Map<String,Object> tasks(
      @RequestAttribute(name="dreamspace.admin.generationRead",required=false) Boolean generationRead,
      @PathVariable UUID id, @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
    ensure(id); if(page<1||pageSize<1||pageSize>100) throw bad("分页参数无效");
    long offset=(long)(page-1)*pageSize;
    List<Map<String,Object>> items=jdbc.queryForList("""
      select %sgt.id,gt.status,gt.image_count,gt.charged_points,gt.reserved_points,gt.created_at,gt.updated_at,
             (select count(*) from generation_assets ga where ga.task_id=gt.id and ga.review_status='approved' and ga.media_type='image') approved_image_count,(select count(*) from generation_assets ga where ga.task_id=gt.id and ga.review_status='approved' and ga.media_type='video') approved_clip_count,(select coalesce(sum(round(ga.duration_ms/1000.0)),0) from generation_assets ga where ga.task_id=gt.id and ga.review_status='approved' and ga.media_type='video') video_seconds
      from generation_tasks gt where gt.user_id=? order by gt.created_at desc,gt.id desc limit ? offset ?
      """.formatted(TaskSpecProjection.columns(generationRead)),id,pageSize,offset);
    long total=jdbc.queryForObject("select count(*) from generation_tasks where user_id=?",Long.class,id);
    return Map.of("items",items,"total",total,"page",page,"pageSize",pageSize);
  }
  @PostMapping @Transactional public Map<String,Object> create(@RequestBody UserRequest req) {
    validate(req,false); if(jdbc.queryForObject("select count(*) from users where lower(email)=lower(?)",Integer.class,req.email())>0) throw bad("邮箱已存在");
    UUID id=jdbc.queryForObject("insert into users(email,password_hash,status) values(?,?,?) returning id",UUID.class,req.email().trim(),bcrypt.encode(req.password()),normalize(req.status())); jdbc.update("insert into credit_accounts(user_id) values(?)",id); return detail(id);
  }
  @PatchMapping("/{id}") @Transactional public Map<String,Object> update(@PathVariable UUID id,@RequestBody UserRequest req) {
    var rows=jdbc.queryForList("select email from users where id=? for update",id);
    if (rows.isEmpty()) throw notFound();
    if (rows.getFirst().get("email")==null) {
      if (req==null || req.status()==null || req.status().isBlank()
          || (req.email()!=null && !req.email().isBlank()) || (req.password()!=null && !req.password().isEmpty()))
        throw bad("该用户尚未绑定邮箱，仅可修改状态");
      jdbc.update("update users set status=?,updated_at=now() where id=?",normalize(req.status()),id);
      return detail(id);
    }
    validate(req,true); if(jdbc.queryForObject("select count(*) from users where lower(email)=lower(?) and id<>?",Integer.class,req.email().trim(),id)>0) throw bad("邮箱已存在");
    jdbc.update("update users set email=?,status=?,updated_at=now() where id=?",req.email().trim(),normalize(req.status()),id); if(req.password()!=null&&!req.password().isBlank()) jdbc.update("update users set password_hash=?,updated_at=now() where id=?",bcrypt.encode(req.password()),id); return detail(id);
  }
  @PostMapping("/{id}/ban") @Transactional public Map<String,Object> ban(@PathVariable UUID id){ensure(id); jdbc.update("update users set status='banned',banned_until='2099-12-31 23:59:59+08',updated_at=now() where id=?",id); return detail(id);}
  @PostMapping("/{id}/unban") @Transactional public Map<String,Object> unban(@PathVariable UUID id){ensure(id); jdbc.update("update users set status='active',banned_until=null,updated_at=now() where id=?",id); return detail(id);}
  @DeleteMapping("/{id}") @Transactional @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable UUID id){ensure(id); try{jdbc.update("delete from users where id=?",id);}catch(Exception e){throw bad("用户存在业务数据，不能删除，请改为封禁");}}
  @PostMapping("/{id}/recharge") @Transactional public Map<String,Object> recharge(@PathVariable UUID id,@RequestBody RechargeRequest req,
      @RequestAttribute(name="dreamspace.admin.employeeNo",required=false) String employeeNo) {
    ensure(id); if(req==null||req.points()<=0||req.points()>10_000_000||req.idempotencyKey()==null||req.idempotencyKey().isBlank()) throw bad("充值参数无效");
    String key="admin-recharge:"+id+":"+req.idempotencyKey().trim();
    jdbc.queryForObject("select user_id from credit_accounts where user_id=? for update",UUID.class,id);
    var existing=jdbc.queryForList("select points,note from credit_transactions where idempotency_key=?",key);
    if(!existing.isEmpty()) {
      long previous=((Number)existing.get(0).get("points")).longValue();
      String previousNote=existing.get(0).get("note")==null?null:String.valueOf(existing.get(0).get("note"));
      if(previous!=req.points() || !Objects.equals(previousNote, req.note())) throw new ResponseStatusException(HttpStatus.CONFLICT,"幂等键已用于不同的充值请求");
      return detail(id);
    }
    UUID transaction=jdbc.queryForObject("insert into credit_transactions(user_id,type,points,idempotency_key,note,created_by) values(?,'recharge',?,?,?,?) returning id",UUID.class,id,req.points(),key,req.note(),employeeNo==null||employeeNo.isBlank()?"admin":employeeNo);
    UUID grant=jdbc.queryForObject("insert into credit_grants(subscription_id,user_id,granted_points,source,source_transaction_id) values(null,?,?, 'admin_recharge',?) returning id",UUID.class,id,req.points(),transaction);
    jdbc.update("update credit_accounts set available_points=available_points+?,updated_at=now() where user_id=?",req.points(),id);
    return detail(id);
  }
  @GetMapping("/{id}/credit-history") public List<Map<String,Object>> creditHistory(@PathVariable UUID id){ensure(id);return jdbc.queryForList("select id,type,points,note,created_by,created_at,task_id from credit_transactions where user_id=? order by created_at desc limit 200",id);}
  private Map<String,Object> detail(UUID id){return jdbc.queryForMap("select u.id,u.email,u.nickname,u.status,u.banned_until,u.created_at,coalesce(ca.available_points,0) available_points,coalesce(ca.frozen_points,0) frozen_points,(select count(*) from generation_tasks gt where gt.user_id=u.id and gt.deleted_at is null) generation_count,(select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='image') approved_image_count,(select count(*) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') approved_clip_count,(select coalesce(sum(round(ga.duration_ms/1000.0)),0) from generation_assets ga join generation_tasks gt2 on gt2.id=ga.task_id where gt2.user_id=u.id and ga.review_status='approved' and ga.media_type='video') video_seconds,(select max(gt3.created_at) from generation_tasks gt3 where gt3.user_id=u.id) last_generation_at from users u left join credit_accounts ca on ca.user_id=u.id where u.id=?",id);}
  private long count(String sql,Object... args){Long value=jdbc.queryForObject(sql,Long.class,args);return value==null?0:value;}
  private void ensure(UUID id){if(jdbc.queryForObject("select count(*) from users where id=?",Integer.class,id)==0)throw notFound();}
  private static void validateDateRange(String from,String to){
    try {
      if(from!=null&&!from.isBlank()) java.time.LocalDate.parse(from);
      if(to!=null&&!to.isBlank()) java.time.LocalDate.parse(to);
      if(from!=null&&!from.isBlank()&&to!=null&&!to.isBlank()&&java.time.LocalDate.parse(from).isAfter(java.time.LocalDate.parse(to))) throw bad("注册日期范围无效");
    } catch(java.time.format.DateTimeParseException e){throw bad("注册日期格式应为 YYYY-MM-DD");}
  }
  private static void validate(UserRequest r,boolean update){if(r==null||r.email()==null||r.email().isBlank()||(!update&&(r.password()==null||r.password().length()<8)))throw bad("用户参数无效");}
  private static String normalize(String s){if(s==null||s.isBlank())return "active"; if(Set.of("active","banned","disabled").contains(s))return s; throw bad("用户状态无效");} private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);} private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"用户不存在");}
  private static String csvValue(Object value){String text=value==null?"":String.valueOf(value); if(!text.isEmpty() && "=+-@".indexOf(text.charAt(0))>=0) text="'"+text; return "\""+text.replace("\"","\"\"").replace("\r"," ").replace("\n"," ")+"\"";}
  public record UserRequest(String email,String password,String status){}
  public record RechargeRequest(long points,String note,String idempotencyKey){}
}
