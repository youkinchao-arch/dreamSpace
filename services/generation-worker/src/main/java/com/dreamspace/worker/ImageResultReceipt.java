package com.dreamspace.worker;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A short-lived envelope, bound to the exact attempt and output positions. No prompt or API key. */
record ImageResultReceipt(UUID task, int attempt, Integer unit, String adapter, String size,
                          String format, List<String> urls) {
  @Override public String toString() { return "ImageResultReceipt[" + task + "," + attempt + "]"; }

  static void clear(JdbcTemplate db,UUID task) {
    db.update("delete from generation_image_receipts where task_id=? and state='received'", task);
  }

  static ImageProvider.ReceiptSink sink(JdbcTemplate db, TransactionTemplate tx, CredentialCipher cipher,
      ObjectMapper json, UUID task, UUID claim, int attempt, Integer unit, String adapter, String size, String format) {
    return (status, requestId, urls) -> {
      var receipt = new ImageResultReceipt(task, attempt, unit, adapter, size, format, urls);
      try {
        receipt.check(task, attempt, unit, urls.size());
        String encrypted = cipher.encrypt(json.writeValueAsString(receipt));
        tx.executeWithoutResult(ignored -> {
          if (db.queryForList("""
              select id from generation_tasks where id=? and status='running' and claim_token=?
                and media_type='image' and per_image=? and image_count>=? for update
              """, task, claim, unit != null, unit == null ? urls.size() : unit + 1).isEmpty()) throw new IllegalStateException();
          // Persist the acknowledgement and receipt atomically, even if this process dies in GET.
          if (db.update("""
              update task_attempts set lifecycle_state='response_received',response_status=?,response_received_at=now(),
                upstream_request_id=?,upstream_image_count=?
              where task_id=? and attempt_no=? and unit_index is not distinct from ? and lifecycle_state='started'
              """, status, requestId, urls.size(), task, attempt, unit) != 1) throw new IllegalStateException();
          db.update("""
              insert into generation_image_receipts(task_id,attempt_no,encrypted_result) values(?,?,?)
              """, task, attempt, encrypted);
        });
      } catch (IOException | RuntimeException failed) {
        // A database outage must not discard a still downloadable result. The consumer fences
        // every storage write, and will report a missing receipt if downloading also fails.
        throw new ReceiptUnavailable();
      }
    };
  }

  void check(UUID expectedTask, int expectedAttempt, Integer expectedUnit, int count) throws IOException {
    if (!expectedTask.equals(task) || expectedAttempt != attempt || !java.util.Objects.equals(expectedUnit, unit)
        || urls == null || count < 1 || count > 8 || urls.size() != count || unit != null && count != 1
        || urls.stream().allMatch(String::isEmpty)) throw new IOException();
    for (String url : urls) if (!url.isEmpty()) {
      if (url.length() > 16_384) throw new IOException();
      PublicImageDownloader.requirePublicUrl(URI.create(url));
    }
  }

  static final class ReceiptUnavailable extends RuntimeException {
    ReceiptUnavailable() { super("Result receipt unavailable"); }
  }
}
