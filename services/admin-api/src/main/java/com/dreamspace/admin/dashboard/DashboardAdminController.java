package com.dreamspace.admin.dashboard;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/admin/dashboard")
public class DashboardAdminController {
  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private final JdbcTemplate jdbc;
  public DashboardAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @GetMapping({"/summary","/snapshot"})
  @org.springframework.transaction.annotation.Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  public Map<String,Object> summary(@RequestParam(required=false) String from, @RequestParam(required=false) String to) {
    LocalDate end = parse(to, LocalDate.now(ZONE));
    LocalDate start = parse(from, end);
    if (start.isAfter(end)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "统计开始日期不能晚于结束日期");
    if (ChronoUnit.DAYS.between(start,end)>365) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"统计日期范围不能超过 366 天");
    OffsetDateTime begin = start.atStartOfDay(ZONE).toOffsetDateTime();
    OffsetDateTime requestedFinish = end.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
    OffsetDateTime finish = requestedFinish.isAfter(OffsetDateTime.now(ZONE)) ? OffsetDateTime.now(ZONE) : requestedFinish;
    if (finish.isBefore(begin)) finish=begin;
    Duration comparisonDuration = Duration.between(begin, finish);
    OffsetDateTime previousBegin = begin.minus(comparisonDuration);
    OffsetDateTime previousFinish = begin;
    // Aggregate charges per task before joining assets. A task can have several
    // assets and several FIFO grant allocations; joining both tables directly
    // would multiply revenue and charged points. Charges are assigned by their
    // own ledger timestamp, so a task created before midnight is not moved into
    // the next day's revenue merely because settlement completed there.
    Map<String,Object> row = jdbc.queryForMap("""
      with charge_by_task as (
        select ct.task_id,
               min(ct.created_at) charge_at,
               coalesce(sum(ca.points), 0) charged_points,
               coalesce(sum(case when s.id is null then 0
                                 else ca.points::numeric * s.price_cents / nullif(s.granted_points, 0) end), 0) revenue_cents
        from credit_transactions ct
        join credit_allocations ca on ca.transaction_id=ct.id
        join credit_grants cg on cg.id=ca.grant_id
        left join subscriptions s on s.id=cg.subscription_id
        where ct.type='charge' and ct.created_at >= ? and ct.created_at < ?
          and exists (select 1 from generation_assets ga where ga.task_id=ct.task_id and ga.review_status='approved')
        group by ct.task_id
      )
      , asset_by_task as (
        select task_id, count(*) filter (where review_status='approved' and media_type='image') success_images,
         count(*) filter (where review_status='approved' and media_type='video') success_clips,
         sum(round(duration_ms/1000.0)) filter (where review_status='approved' and media_type='video') video_seconds
        from generation_assets group by task_id
      )
      select coalesce(sum(cbt.revenue_cents),0) revenue_cents,
             coalesce(sum(cbt.charged_points),0) charged_points,
             coalesce(sum(abt.success_images),0) success_images,
             coalesce(sum(abt.success_clips),0) success_clips,coalesce(sum(abt.video_seconds),0) video_seconds,
             (select count(*) from generation_tasks where status='queued') queued_tasks,
             (select count(*) from redemption_records rr where rr.redeemed_at >= ? and rr.redeemed_at < ?) redemptions,
             (select count(*) from generation_tasks where status='running') running_tasks,
             (select count(*) from generation_tasks where status='reviewing') reviewing_tasks,
             (select count(*) from generation_tasks where status='reconciliation_required') reconciliation_tasks
      from charge_by_task cbt left join asset_by_task abt on abt.task_id=cbt.task_id
      """, begin, finish, begin, finish);
    Map<String,Object> previousRow = periodSummary(previousBegin, previousFinish);
    List<Map<String,Object>> ranking = jdbc.queryForList("""
      with charge_by_task as (
        select ct.task_id, coalesce(sum(ca.points),0) charged_points
        from credit_transactions ct
        join credit_allocations ca on ca.transaction_id=ct.id
        where ct.type='charge' and ct.created_at >= ? and ct.created_at < ?
          and exists (select 1 from generation_assets ga where ga.task_id=ct.task_id and ga.review_status='approved')
        group by ct.task_id
      ), asset_by_task as (
        select task_id, count(*) filter (where review_status='approved' and media_type='image') success_images,
         count(*) filter (where review_status='approved' and media_type='video') success_clips,
         sum(round(duration_ms/1000.0)) filter (where review_status='approved' and media_type='video') video_seconds
        from generation_assets group by task_id
      )
      select gt.user_id, u.email, u.nickname,
             coalesce(sum(abt.success_images),0) success_images,
             coalesce(sum(abt.success_clips),0) success_clips,coalesce(sum(abt.video_seconds),0) video_seconds,
             coalesce(sum(cbt.charged_points),0) charged_points
      from generation_tasks gt join users u on u.id=gt.user_id
      join charge_by_task cbt on cbt.task_id=gt.id
      left join asset_by_task abt on abt.task_id=gt.id
      group by gt.user_id,u.email,u.nickname order by charged_points desc, success_images desc, gt.user_id asc limit 10
      """, begin, finish);
    List<Map<String,Object>> trend = jdbc.queryForList("""
      with charge_by_task as (
        select ct.task_id, min(ct.created_at) charge_at, coalesce(sum(ca.points),0) charged_points,
               coalesce(sum(case when s.id is null then 0 else ca.points::numeric * s.price_cents / nullif(s.granted_points,0) end),0) revenue_cents
        from credit_transactions ct
        join credit_allocations ca on ca.transaction_id=ct.id
        join credit_grants cg on cg.id=ca.grant_id
        left join subscriptions s on s.id=cg.subscription_id
        where ct.type='charge' and ct.created_at >= ? and ct.created_at < ?
          and exists (select 1 from generation_assets ga where ga.task_id=ct.task_id and ga.review_status='approved')
        group by ct.task_id
      ), asset_by_task as (
        select task_id, count(*) filter (where review_status='approved' and media_type='image') success_images,
         count(*) filter (where review_status='approved' and media_type='video') success_clips,
         sum(round(duration_ms/1000.0)) filter (where review_status='approved' and media_type='video') video_seconds
        from generation_assets group by task_id
      )
      select (cbt.charge_at at time zone 'Asia/Shanghai')::date trend_day,
             coalesce(sum(abt.success_images),0) success_images,
             coalesce(sum(abt.success_clips),0) success_clips,coalesce(sum(abt.video_seconds),0) video_seconds,
             coalesce(sum(cbt.charged_points),0) charged_points,
             coalesce(sum(cbt.revenue_cents),0) revenue_cents
      from charge_by_task cbt left join asset_by_task abt on abt.task_id=cbt.task_id
      group by trend_day order by trend_day
      """, begin, finish);
    Map<String,Object> response=new LinkedHashMap<>();
    response.put("from", start.toString()); response.put("to", end.toString());
    response.put("actualFrom",begin.toString()); response.put("actualTo",finish.toString());
    response.put("computedAt", OffsetDateTime.now(ZONE).toString());
    response.put("eventBasis", "charge.created_at"); response.put("timezone", ZONE.getId());
    response.put("summary", row); response.put("previousSummary", previousRow);
    response.put("comparisonFrom", previousBegin.toString()); response.put("comparisonTo", previousFinish.toString());
    response.put("userRanking", ranking); response.put("dailyTrend", trend);
    return response;
  }

  private Map<String,Object> periodSummary(OffsetDateTime begin, OffsetDateTime finish) {
    return jdbc.queryForMap("""
      with charge_by_task as (
        select ct.task_id, coalesce(sum(ca.points),0) charged_points,
               coalesce(sum(case when s.id is null then 0 else ca.points::numeric*s.price_cents/nullif(s.granted_points,0) end),0) revenue_cents
        from credit_transactions ct join credit_allocations ca on ca.transaction_id=ct.id
        join credit_grants cg on cg.id=ca.grant_id left join subscriptions s on s.id=cg.subscription_id
        where ct.type='charge' and ct.created_at>=? and ct.created_at<?
          and exists(select 1 from generation_assets ga where ga.task_id=ct.task_id and ga.review_status='approved')
        group by ct.task_id
      ), assets as (select task_id,count(*) filter (where review_status='approved' and media_type='image') success_images,
         count(*) filter (where review_status='approved' and media_type='video') success_clips,
         sum(round(duration_ms/1000.0)) filter (where review_status='approved' and media_type='video') video_seconds from generation_assets group by task_id)
      select coalesce(sum(c.revenue_cents),0) revenue_cents,
             coalesce(sum(c.charged_points),0) charged_points,
             coalesce(sum(a.success_images),0) success_images,
             coalesce(sum(a.success_clips),0) success_clips,coalesce(sum(a.video_seconds),0) video_seconds,
             (select count(*) from redemption_records where redeemed_at>=? and redeemed_at<?) redemptions
      from charge_by_task c left join assets a on a.task_id=c.task_id
      """, begin, finish, begin, finish);
  }

  @GetMapping("/details")
  @org.springframework.transaction.annotation.Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  public Map<String,Object> details(@RequestParam(required=false) String metric,
      @RequestParam(required=false) String from, @RequestParam(required=false) String to,
      @RequestParam(required=false) String userId, @RequestParam(defaultValue="1") int page,
      @RequestParam(defaultValue="20") int pageSize) {
    LocalDate end=parse(to,LocalDate.now(ZONE)), start=parse(from,end);
    if(start.isAfter(end)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"统计开始日期不能晚于结束日期");
    if(ChronoUnit.DAYS.between(start,end)>365) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"统计日期范围不能超过 366 天");
    if(page<1||pageSize<1||pageSize>100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"分页参数无效");
    UUID user=parseUuid(userId,"用户 ID");
    OffsetDateTime begin=start.atStartOfDay(ZONE).toOffsetDateTime(), requestedFinish=end.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
    OffsetDateTime finish=requestedFinish.isAfter(OffsetDateTime.now(ZONE))?OffsetDateTime.now(ZONE):requestedFinish;
    if(finish.isBefore(begin))finish=begin;
    String selected=switch(metric==null?"all":metric){case "revenue","charged_points","success_images","success_clips","all" -> metric==null?"all":metric; default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"统计指标无效");};
    String userFilter=(user==null?"":" and gt.user_id=?") + switch(selected) {
      case "success_images" -> " and gt.media_type='image'";
      case "success_clips" -> " and gt.media_type='video'";
      default -> "";
    };
    String chargeCte="""
      with charge_by_task as (
        select ct.task_id,min(ct.created_at) charge_at,coalesce(sum(ca.points),0) charged_points,
          coalesce(sum(case when s.id is null then 0 else ca.points::numeric*s.price_cents/nullif(s.granted_points,0) end),0) revenue_cents
        from credit_transactions ct join credit_allocations ca on ca.transaction_id=ct.id
          join credit_grants cg on cg.id=ca.grant_id left join subscriptions s on s.id=cg.subscription_id
        where ct.type='charge' and ct.created_at>=? and ct.created_at<?
          and exists(select 1 from generation_assets ga where ga.task_id=ct.task_id and ga.review_status='approved')
        group by ct.task_id
      ), assets as (select task_id,count(*) filter (where review_status='approved' and media_type='image') success_images,
         count(*) filter (where review_status='approved' and media_type='video') success_clips,
         sum(round(duration_ms/1000.0)) filter (where review_status='approved' and media_type='video') video_seconds from generation_assets group by task_id)
      """;
    String sql=chargeCte+"""
      select gt.id task_id,gt.user_id,u.email,u.nickname,cbt.charge_at,cbt.charged_points,cbt.revenue_cents,
        coalesce(a.success_images,0) success_images,coalesce(a.success_clips,0) success_clips,coalesce(a.video_seconds,0) video_seconds,gt.status,gt.created_at task_created_at
      from charge_by_task cbt join generation_tasks gt on gt.id=cbt.task_id join users u on u.id=gt.user_id
        left join assets a on a.task_id=gt.id where true
      """ + userFilter + " order by cbt.charge_at desc,gt.id desc limit ? offset ?";
    List<Object> args=new ArrayList<>(List.of(begin,finish)); if(user!=null)args.add(user); args.add(pageSize); args.add((long)(page-1)*pageSize);
    List<Map<String,Object>> items=jdbc.queryForList(sql,args.toArray());
    String countSql=chargeCte+"select count(*) from charge_by_task cbt join generation_tasks gt on gt.id=cbt.task_id where true"+userFilter;
    List<Object> countArgs=new ArrayList<>(List.of(begin,finish)); if(user!=null)countArgs.add(user);
    long total=count(countSql,countArgs.toArray());
    Map<String,Object> result=new LinkedHashMap<>(); result.put("items",items); result.put("total",total); result.put("page",page); result.put("pageSize",pageSize); result.put("metric",selected); result.put("eventBasis","charge.created_at"); result.put("from",begin.toString()); result.put("to",finish.toString()); result.put("computedAt",OffsetDateTime.now(ZONE).toString()); result.put("timezone",ZONE.getId()); return result;
  }

  private long count(String sql,Object... args){Long value=jdbc.queryForObject(sql,Long.class,args);return value==null?0:value;}
  private static UUID parseUuid(String value,String label){if(value==null||value.isBlank())return null;try{return UUID.fromString(value);}catch(IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,label+"格式无效");}}
  private static LocalDate parse(String value, LocalDate fallback) {
    if (value == null || value.isBlank()) return fallback;
    try { return LocalDate.parse(value); } catch (DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "统计日期格式应为 YYYY-MM-DD"); }
  }
}
