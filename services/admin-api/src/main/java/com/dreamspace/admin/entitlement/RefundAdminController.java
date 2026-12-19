package com.dreamspace.admin.entitlement;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Internal refund ledger. Cash movement remains with the external shop/manual support (Q13). */
@RestController
@RequestMapping("/api/admin/refunds")
public class RefundAdminController {
  private final JdbcTemplate jdbc;
  public RefundAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @GetMapping
  public List<Map<String,Object>> list(@RequestParam(required=false) String orderNo) {
    String q = orderNo == null ? "" : orderNo.trim();
    return jdbc.queryForList("select id,external_order_no,user_id,code_id,refund_points,status,reason,created_at,completed_at,expires_at from refund_orders where (?='' or external_order_no=?) order by created_at desc limit 200", q, q);
  }

  @GetMapping("/{orderNo}")
  public Map<String,Object> get(@PathVariable String orderNo) {
    try { return jdbc.queryForMap("select id,external_order_no,user_id,code_id,refund_points,status,reason,created_at,completed_at,expires_at from refund_orders where external_order_no=?", orderNo); }
    catch (org.springframework.dao.EmptyResultDataAccessException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退款订单不存在"); }
  }

  @PostMapping
  @Transactional
  public Map<String,Object> request(@RequestBody RefundRequest req) {
    if (req == null || blank(req.externalOrderNo()) || req.userId() == null || blank(req.idempotencyKey())) throw bad("退款订单参数无效");
    var existing = jdbc.queryForList("select id,external_order_no,user_id,code_id,refund_points,status,reason,created_at,completed_at,expires_at from refund_orders where idempotency_key=?", req.idempotencyKey());
    if (!existing.isEmpty()) return existing.getFirst();
    var sameOrder = jdbc.queryForList("select id,external_order_no,user_id,code_id,refund_points,status,reason,created_at,completed_at,expires_at from refund_orders where external_order_no=?", req.externalOrderNo());
    if (!sameOrder.isEmpty()) {
      if (!req.userId().equals(sameOrder.getFirst().get("user_id"))) throw bad("外部订单已关联其他用户");
      return sameOrder.getFirst();
    }
    var code = jdbc.queryForList("select id from redemption_codes where external_order_no=? for update", req.externalOrderNo());
    UUID codeId = code.isEmpty() ? null : (UUID) code.getFirst().get("id");
    UUID id = jdbc.queryForObject("insert into refund_orders(external_order_no,code_id,user_id,refund_points,status,reason,idempotency_key) values(?,?,?,0,'requested',?,?) returning id", UUID.class,
        req.externalOrderNo(), codeId, req.userId(), req.reason(), req.idempotencyKey());
    return get(req.externalOrderNo());
  }

  /**
   * Mark internal compensation complete and credit the user's account atomically.
   * Actual cash refund is handled by support/shop. A requested order row is locked so
   * retries can only produce one refund transaction and one refund grant.
   */
  @PostMapping("/{orderNo}/complete")
  @Transactional
  public Map<String,Object> complete(@PathVariable String orderNo, @RequestBody CompleteRequest req) {
    if (req == null || !Set.of("completed","rejected").contains(req.status())
        || (req.refundPoints() != null && req.refundPoints() < 0)) throw bad("退款状态或点数无效");
    Map<String,Object> order;
    try {
      order = jdbc.queryForMap("select id,external_order_no,user_id,code_id,refund_points,status,reason,created_at,completed_at,expires_at from refund_orders where external_order_no=? for update", orderNo);
    } catch (org.springframework.dao.EmptyResultDataAccessException e) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退款订单不存在");
    }
    if (!"requested".equals(order.get("status"))) return order;

    long points = req.refundPoints() == null ? ((Number) order.get("refund_points")).longValue() : req.refundPoints();
    if ("completed".equals(req.status()) && points > 0) {
      UUID userId = (UUID) order.get("user_id");
      UUID transaction = jdbc.queryForObject("""
          insert into credit_transactions(user_id,type,points,idempotency_key,note,created_by)
          values(?,'refund',?,?,?,?) returning id
          """, UUID.class, userId, points, "refund:" + orderNo, req.reason(), "admin");
      jdbc.update("""
          insert into credit_grants(subscription_id,user_id,granted_points,source,source_transaction_id)
          values(null,?,?, 'refund',?)
          """, userId, points, transaction);
      if (jdbc.update("update credit_accounts set available_points=available_points+?,updated_at=now() where user_id=?", points, userId) != 1)
        throw new IllegalStateException("额度账户不存在");
    }
    jdbc.update("update refund_orders set status=?,refund_points=?,reason=coalesce(?,reason),completed_at=now() where external_order_no=? and status='requested'", req.status(), points, req.reason(), orderNo);
    return get(orderNo);
  }
  private static boolean blank(String s){return s==null||s.isBlank()||s.length()>128;}
  private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);}
  public record RefundRequest(String externalOrderNo, UUID userId, String idempotencyKey, String reason) {}
  public record CompleteRequest(String status, Long refundPoints, String reason) {}
}
