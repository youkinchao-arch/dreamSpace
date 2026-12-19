package com.dreamspace.shared.payment;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Caller supplies a transaction. Account locks serialize refunds with FIFO allocation and settlement. */
public final class PaymentRefundLedger {
  private final JdbcTemplate jdbc;

  public PaymentRefundLedger(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public Map<String,Object> request(UUID user, UUID orderId, String reason) {
    if (reason != null && reason.length() > 2000) throw conflict("退款原因最多 2000 字");
    var orders = jdbc.queryForList("select * from payment_orders where id=? and user_id=? for update", orderId, user);
    if (orders.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "订单不存在");
    var order = orders.getFirst();
    lockAccount(user);
    var existing = jdbc.queryForList("select * from payment_refunds where payment_order_id=? for update", orderId);
    if (!existing.isEmpty()) {
      var refund = existing.getFirst();
      if (refund.get("grant_id") == null || refund.get("hold_transaction_id") == null) {
        throw conflict("历史退款申请缺少额度保留凭据，请联系管理员核查，未自动重复申请");
      }
      if ("requested".equals(refund.get("status"))) {
        if (!"refund_requested".equals(order.get("status"))) throw conflict("退款状态与订单状态不一致，请联系管理员核查");
        verifyHold(order, refund, user);
      } else verifySettlement(order, refund, user);
      return get((UUID) refund.get("id"));
    }
    if (!"credited".equals(order.get("status"))) throw conflict("当前订单不可申请退款");
    var grants = jdbc.queryForList("select * from credit_grants where source_transaction_id=? and user_id=? for update", order.get("credit_transaction_id"), user);
    long points = ((Number) order.get("granted_points")).longValue();
    if (grants.size() != 1) throw conflict("原充值额度记录不完整，请联系管理员核查");
    var grant = grants.getFirst();
    if (number(grant,"granted_points") != points || number(grant,"consumed_points") != 0
        || number(grant,"refunded_points") != 0 || number(grant,"refund_held_points") != 0) {
      throw conflict("原充值额度已消费或不可完整回收，暂不支持退款");
    }
    Long reservations = jdbc.queryForObject("""
        select count(*) from credit_allocations ca
        join credit_transactions ct on ct.id=ca.transaction_id and ct.type='reserve'
        join generation_tasks gt on gt.id=ct.task_id
        where ca.grant_id=? and gt.status in ('queued','running','reviewing','reconciliation_required')
        """, Long.class, grant.get("id"));
    if (reservations != null && reservations > 0) throw conflict("该笔充值存在进行中的生图预占，请在任务结束后申请退款");
    if (jdbc.update("update credit_accounts set available_points=available_points-?,refund_held_points=refund_held_points+?,updated_at=now() where user_id=? and available_points>=?", points, points, user, points) != 1) {
      throw conflict("可用额度与原充值记录不一致，请联系管理员核查");
    }
    UUID refund = UUID.randomUUID();
    UUID transaction = movement(user, "refund_hold", points, "payment-refund-hold:" + refund, "在线退款申请保留额度", null);
    jdbc.update("update credit_grants set refund_held_points=? where id=?", points, grant.get("id"));
    jdbc.update("""
        insert into payment_refunds(id,payment_order_id,user_id,status,amount_minor,refund_points,reason,idempotency_key,grant_id,hold_transaction_id)
        values(?,?,?,'requested',?,?,?,?,?,?)
        """, refund, orderId, user, order.get("amount_minor"), points, reason, "payment-refund:" + orderId, grant.get("id"), transaction);
    jdbc.update("update payment_orders set status='refund_requested',updated_at=now() where id=?", orderId);
    return get(refund);
  }

  public Map<String,Object> complete(UUID refund, String status, String actor) {
    if (status == null || !Set.of("refunded","rejected","failed").contains(status)) throw conflict("退款状态无效");
    var records = jdbc.queryForList("select user_id,payment_order_id from payment_refunds where id=?", refund);
    if (records.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退款申请不存在");
    UUID user = (UUID) records.getFirst().get("user_id");
    var order = jdbc.queryForMap("select * from payment_orders where id=? for update", records.getFirst().get("payment_order_id"));
    lockAccount(user);
    var row = jdbc.queryForMap("select * from payment_refunds where id=? for update", refund);
    if (Set.of("refunded","rejected","failed").contains(row.get("status"))) {
      if (!status.equals(row.get("status"))) throw conflict("退款已按其他状态结单，请刷新后核查");
      return get(refund);
    }
    if (row.get("grant_id") == null || row.get("hold_transaction_id") == null || !"refund_requested".equals(order.get("status"))) {
      throw conflict("退款缺少一致的额度保留凭据，请联系管理员核查历史申请");
    }
    var grant = verifyHold(order, row, user);
    long points = number(row,"refund_points");
    boolean returned = "refunded".equals(status);
    if (jdbc.update("update credit_accounts set refund_held_points=refund_held_points-?,available_points=available_points+?,updated_at=now() where user_id=? and refund_held_points>=?", points, returned ? 0 : points, user, points) != 1) {
      throw conflict("账户退款保留额度不足，请联系管理员核查");
    }
    jdbc.update("update credit_grants set refund_held_points=0,refunded_points=? where id=?", returned ? points : 0, grant.get("id"));
    UUID transaction = movement(user, returned ? "payment_refund" : "refund_release", points, "payment-refund-settle:" + refund, returned ? "在线退款完成回收额度" : "在线退款未完成释放额度", actor);
    jdbc.update("update payment_refunds set status=?,completed_at=now(),settlement_transaction_id=? where id=?", status, transaction, refund);
    jdbc.update("update payment_orders set status=?,updated_at=now() where id=?", returned ? "refunded" : "credited", order.get("id"));
    return get(refund);
  }

  private Map<String,Object> verifyHold(Map<String,Object> order, Map<String,Object> refund, UUID user) {
    long points = number(refund,"refund_points");
    var grants = jdbc.queryForList("select * from credit_grants where id=? and user_id=? for update", refund.get("grant_id"), user);
    var holds = jdbc.queryForList("select id,user_id,type,points,idempotency_key from credit_transactions where id=?", refund.get("hold_transaction_id"));
    if (grants.size() != 1 || holds.size() != 1) throw conflict("退款额度保留记录不存在，请联系管理员核查");
    var grant = grants.getFirst(); var hold = holds.getFirst();
    UUID refundId = (UUID) refund.get("id");
    if (!order.get("credit_transaction_id").equals(grant.get("source_transaction_id"))
        || number(grant,"refund_held_points") != points || number(grant,"granted_points") != points
        || number(grant,"consumed_points") != 0 || number(grant,"refunded_points") != 0
        || !user.equals(hold.get("user_id")) || !"refund_hold".equals(hold.get("type"))
        || number(hold,"points") != points || !("payment-refund-hold:"+refundId).equals(hold.get("idempotency_key"))) {
      throw conflict("退款保留额度与原充值记录不一致，请联系管理员核查");
    }
    return grant;
  }

  private void verifySettlement(Map<String,Object> order, Map<String,Object> refund, UUID user) {
    String status=String.valueOf(refund.get("status"));long points=number(refund,"refund_points");UUID refundId=(UUID)refund.get("id");Object settlementId=refund.get("settlement_transaction_id");
    String transactionType="refunded".equals(status)?"payment_refund":"refund_release";
    if(!Set.of("refunded","rejected","failed").contains(status)||settlementId==null
        || !("refunded".equals(status)?"refunded":"credited").equals(order.get("status"))) throw conflict("历史退款结单状态或凭据不一致，请联系管理员核查");
    var grants=jdbc.queryForList("select * from credit_grants where id=? and user_id=? for update",refund.get("grant_id"),user);
    var transactions=jdbc.queryForList("select user_id,type,points,idempotency_key from credit_transactions where id=?",settlementId);
    if(grants.size()!=1||transactions.size()!=1)throw conflict("退款结单流水缺失，请联系管理员核查");var grant=grants.getFirst();var tx=transactions.getFirst();
    long refunded="refunded".equals(status)?points:0;
    if(!order.get("credit_transaction_id").equals(grant.get("source_transaction_id"))||number(grant,"granted_points")!=points||number(grant,"consumed_points")!=0||number(grant,"refund_held_points")!=0||number(grant,"refunded_points")!=refunded
        ||!user.equals(tx.get("user_id"))||!transactionType.equals(tx.get("type"))||number(tx,"points")!=points||!("payment-refund-settle:"+refundId).equals(tx.get("idempotency_key")))throw conflict("退款结单流水与原充值额度不一致，请联系管理员核查");
  }

  private void lockAccount(UUID user) {
    if (jdbc.queryForList("select user_id from credit_accounts where user_id=? for update", user).isEmpty()) throw conflict("额度账户不存在");
  }
  private UUID movement(UUID user, String type, long points, String key, String note, String actor) {
    return jdbc.queryForObject("insert into credit_transactions(user_id,type,points,idempotency_key,note,created_by) values(?,?,?,?,?,?) returning id", UUID.class, user, type, points, key, note, actor);
  }
  private Map<String,Object> get(UUID id) {
    return jdbc.queryForMap("select id,payment_order_id,user_id,status,amount_minor,refund_points,reason,created_at,completed_at,grant_id,hold_transaction_id,settlement_transaction_id from payment_refunds where id=?", id);
  }
  private static long number(Map<String,Object> row, String key) { return ((Number) row.get(key)).longValue(); }
  private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
