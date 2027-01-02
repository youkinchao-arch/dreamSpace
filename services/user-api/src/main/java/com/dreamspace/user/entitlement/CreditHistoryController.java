package com.dreamspace.user.entitlement;

import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/credits")
public class CreditHistoryController {
  private final UserAuthService auth; private final JdbcTemplate jdbc;
  public CreditHistoryController(UserAuthService auth, JdbcTemplate jdbc) { this.auth = auth; this.jdbc = jdbc; }
  @GetMapping("/history")
  public List<Map<String,Object>> history(HttpServletRequest request) {
    var user = auth.require(token(request));
    return jdbc.queryForList("""
        select ct.id,ct.type,ct.points,ct.note,ct.created_at,ct.task_id,
               case when ct.type='recharge' and ct.idempotency_key like 'payment:%' then 'billing.onlineTopup' when ct.type='refund_hold' then 'billing.refundHold' when ct.type='refund_release' then 'billing.refundRelease' when ct.type='payment_refund' then 'billing.paymentRefund' when ct.task_id is not null and ct.type='reserve' then 'billing.taskReserve' when ct.task_id is not null and ct.type='charge' then 'billing.taskCharge' when ct.task_id is not null and ct.type='release' then 'billing.taskRelease' else null end note_key,
               gt.prompt,gt.aspect_ratio,gt.resolution,gt.image_count,gt.image_model_name,gt.image_publication_version,
               gt.media_type,gt.video_model_name,gt.video_publication_version,gt.duration_seconds,gt.clip_count,
               case when gt.video_parameters->'materials' is not null then 'materials' else gt.video_parameters->>'mode' end video_mode,gt.video_parameters->>'unit' video_unit,
               (gt.video_parameters->>'points')::int video_unit_points,
               (gt.video_parameters->>'promotion')::boolean video_promotion,
               gt.image_parameters->>'size' requested_size,
               gt.image_pricing_snapshot->>'mode' image_mode,
               (gt.image_pricing_snapshot->>'points')::int image_unit_points,
               (gt.image_pricing_snapshot->>'promotion')::boolean image_promotion
        from credit_transactions ct left join generation_tasks gt on gt.id=ct.task_id and gt.user_id=ct.user_id
        where ct.user_id=? order by ct.created_at desc limit 200
        """, user.userId());
  }

  @GetMapping("/history/page")
  public ResponseEntity<HistoryPage> historyPage(HttpServletRequest request,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int limit,
      @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to) {
    UUID ownerId = auth.require(token(request)).userId();
    if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页记录数量须为 1–100");
    if (from != null && to != null && !from.isBefore(to)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "结束时间须晚于开始时间");
    var args = new ArrayList<Object>(); args.add(ownerId);
    String range = "";
    if (from != null) { range += " and ct.created_at>=?"; args.add(Timestamp.from(from)); }
    if (to != null) { range += " and ct.created_at<?"; args.add(Timestamp.from(to)); }
    String after = "";
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        args.add(Timestamp.from(Instant.parse(parts[0]))); args.add(UUID.fromString(parts[1]));
        after = " and (ct.created_at,ct.id)<(?,?)";
      } catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "记录分页标记无效"); }
    }
    args.add(limit + 1);
    var rows = jdbc.queryForList("""
        select ct.id,ct.type,ct.points,ct.note,ct.created_at,ct.task_id,
               case when ct.type='recharge' and ct.idempotency_key like 'payment:%' then 'billing.onlineTopup' when ct.type='refund_hold' then 'billing.refundHold' when ct.type='refund_release' then 'billing.refundRelease' when ct.type='payment_refund' then 'billing.paymentRefund' when ct.task_id is not null and ct.type='reserve' then 'billing.taskReserve' when ct.task_id is not null and ct.type='charge' then 'billing.taskCharge' when ct.task_id is not null and ct.type='release' then 'billing.taskRelease' else null end note_key,gt.prompt,gt.aspect_ratio,gt.resolution,gt.image_count,gt.image_model_name,gt.image_publication_version,
               gt.media_type,gt.video_model_name,gt.video_publication_version,gt.duration_seconds,gt.clip_count,
               case when gt.video_parameters->'materials' is not null then 'materials' else gt.video_parameters->>'mode' end video_mode,gt.video_parameters->>'unit' video_unit,
               (gt.video_parameters->>'points')::int video_unit_points,
               (gt.video_parameters->>'promotion')::boolean video_promotion,
               gt.image_parameters->>'size' requested_size,
               gt.image_pricing_snapshot->>'mode' image_mode,
               (gt.image_pricing_snapshot->>'points')::int image_unit_points,
               (gt.image_pricing_snapshot->>'promotion')::boolean image_promotion
        from credit_transactions ct left join generation_tasks gt on gt.id=ct.task_id and gt.user_id=ct.user_id
        where ct.user_id=?
        """ + range + after + " order by ct.created_at desc,ct.id desc limit ?", args.toArray());
    boolean more = rows.size() > limit;
    var items = List.copyOf(rows.subList(0, Math.min(limit, rows.size())));
    String next = null;
    if (more) {
      var last = items.getLast();
      next = Base64.getUrlEncoder().withoutPadding().encodeToString(
          (((Timestamp)last.get("created_at")).toInstant() + "," + last.get("id")).getBytes(StandardCharsets.UTF_8));
    }
    return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(new HistoryPage(items, next));
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> invalid(ResponseStatusException error) { return ResponseEntity.status(error.getStatusCode()).build(); }
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Void> invalidParameter() { return ResponseEntity.badRequest().build(); }
  public record HistoryPage(List<Map<String,Object>> items, String nextCursor) {}
  private String token(HttpServletRequest request) {
    String h=request.getHeader("Authorization");
    if(h==null||!h.startsWith("Bearer ")) throw new UserAuthService.UnauthorizedException();
    return h.substring(7);
  }
}
