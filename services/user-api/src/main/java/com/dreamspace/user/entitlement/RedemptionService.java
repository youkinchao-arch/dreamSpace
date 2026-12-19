package com.dreamspace.user.entitlement;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RedemptionService {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
  public RedemptionService(JdbcTemplate jdbc) { this.jdbc = jdbc; this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())); }

  public Result redeem(UUID userId, String rawCode) {
    if (rawCode == null || rawCode.isBlank()) throw new InvalidRedemptionException();
    return tx.execute(status -> {
      var rows = jdbc.queryForList("""
          select rc.id,rc.code_slow_hash,rc.status,rc.plan_version_id,p.code plan_code,
                 pv.price_cents,pv.grant_points
          from redemption_codes rc join plan_versions pv on pv.id=rc.plan_version_id
          join plans p on p.id=pv.plan_id where rc.code_fingerprint=? for update
          """, fingerprint(rawCode));
      if (rows.isEmpty()) throw new InvalidRedemptionException();
      var code = rows.getFirst();
      UUID codeId = (UUID) code.get("id");
      if (!"available".equals(code.get("status"))) {
        // A retry from the same user returns the original result. Other users
        // still receive the normal invalid-code response without revealing who redeemed it.
        var redeemed = jdbc.queryForList("""
            select rr.subscription_id,s.plan_code_snapshot,s.granted_points
            from redemption_records rr join subscriptions s on s.id=rr.subscription_id
            where rr.code_id=? and rr.user_id=?
            """, codeId, userId);
        if (!redeemed.isEmpty()) {
          var previous = redeemed.getFirst();
          return new Result((UUID) previous.get("subscription_id"), String.valueOf(previous.get("plan_code_snapshot")),
              ((Number) previous.get("granted_points")).longValue());
        }
        throw new InvalidRedemptionException();
      }
      if (!bcrypt.matches(rawCode, String.valueOf(code.get("code_slow_hash")))) throw new InvalidRedemptionException();
      UUID subscription = jdbc.queryForObject("""
          insert into subscriptions(user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points)
          values(?,?,?,?,?) returning id
          """, UUID.class, userId, code.get("plan_version_id"), code.get("plan_code"), code.get("price_cents"), code.get("grant_points"));
      UUID transaction = jdbc.queryForObject("""
          insert into credit_transactions(user_id,type,points,idempotency_key,note)
          values(?,'recharge',?,?,'兑换码充值') returning id
          """, UUID.class, userId, code.get("grant_points"), "redemption:" + codeId);
      jdbc.update("insert into credit_grants(subscription_id,user_id,granted_points,source,source_transaction_id) values(?,?,?,'subscription',?)",
          subscription, userId, code.get("grant_points"), transaction);
      jdbc.update("insert into redemption_records(code_id,user_id,subscription_id) values(?,?,?)", codeId, userId, subscription);
      jdbc.update("update redemption_codes set status='redeemed',redeemed_at=now() where id=? and status='available'", codeId);
      if (jdbc.update("update credit_accounts set available_points=available_points+?,updated_at=now() where user_id=?", code.get("grant_points"), userId) != 1)
        throw new IllegalStateException("额度账户不存在");
      return new Result(subscription, String.valueOf(code.get("plan_code")), ((Number) code.get("grant_points")).longValue());
    });
  }
  static String fingerprint(String code) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
  public record Result(UUID subscriptionId, String planCode, long points) {}
  public static class InvalidRedemptionException extends RuntimeException {}
}
