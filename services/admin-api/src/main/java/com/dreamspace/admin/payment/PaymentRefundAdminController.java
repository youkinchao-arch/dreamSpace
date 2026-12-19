package com.dreamspace.admin.payment;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
@RestController @RequestMapping("/api/admin/payments/refunds")
public class PaymentRefundAdminController {
  private final JdbcTemplate jdbc; public PaymentRefundAdminController(JdbcTemplate jdbc){this.jdbc=jdbc;}
  @GetMapping public List<Map<String,Object>> list(){return jdbc.queryForList("select pr.id,pr.payment_order_id,pr.user_id,pr.status,pr.amount_minor,pr.refund_points,pr.reason,pr.created_at,pr.completed_at,po.provider,po.provider_order_id from payment_refunds pr join payment_orders po on po.id=pr.payment_order_id order by pr.created_at desc limit 200");}
  @PostMapping("/{id}/complete") @Transactional public Map<String,Object> complete(@PathVariable UUID id,@RequestBody Complete body){if(body==null)throw bad("退款状态无效");return new com.dreamspace.shared.payment.PaymentRefundLedger(jdbc).complete(id,body.status(),"admin");}

  private Map<String,Object> get(UUID id){try{return jdbc.queryForMap("select id,payment_order_id,user_id,status,amount_minor,refund_points,reason,created_at,completed_at from payment_refunds where id=?",id);}catch(Exception e){throw new ResponseStatusException(HttpStatus.NOT_FOUND,"退款申请不存在");}}
  private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);} public record Complete(String status){}
}
