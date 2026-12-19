package com.dreamspace.worker;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * PostgreSQL-backed execution admission shared by every worker instance.
 * Call only inside the transaction which claims a task or starts an attempt.
 */
final class GenerationConcurrencyGate {
  private final JdbcTemplate jdbc;
  private final int perUserLimit;
  private final int perNodeLimit;
  private final int platformLimit;

  GenerationConcurrencyGate(JdbcTemplate jdbc, int perUserLimit, int perNodeLimit, int platformLimit) {
    this.jdbc = jdbc;
    this.perUserLimit = Math.max(0, perUserLimit);
    this.perNodeLimit = Math.max(0, perNodeLimit);
    this.platformLimit = Math.max(0, platformLimit);
  }

  boolean tryAdmitTask(Object userId, Object endpointId) {
    List<String> resources = new ArrayList<>();
    if (platformLimit > 0) resources.add("platform");
    if (perUserLimit > 0) resources.add("user:" + userId);
    if (perNodeLimit > 0 && endpointId != null) resources.add("endpoint:" + endpointId);
    lock(resources);

    if (platformLimit > 0 && count("select count(*) from generation_tasks where status='running'") >= platformLimit) {
      return false;
    }
    if (perUserLimit > 0 && count("select count(*) from generation_tasks where status='running' and user_id=?", userId) >= perUserLimit) {
      return false;
    }
    return perNodeLimit == 0 || endpointId == null || activeOnEndpoint(endpointId) < perNodeLimit;
  }

  boolean tryAdmitEndpoint(Object endpointId) {
    if (perNodeLimit == 0 || endpointId == null) return true;
    lock(List.of("endpoint:" + endpointId));
    return activeOnEndpoint(endpointId) < perNodeLimit;
  }

  private long activeOnEndpoint(Object endpointId) {
    Long active = jdbc.queryForObject("""
        select count(*) from generation_tasks t
        join lateral (
          select a.model_endpoint_id, a.lifecycle_state
          from task_attempts a where a.task_id=t.id
          order by a.attempt_no desc limit 1
        ) latest on true
        where t.status='running' and latest.model_endpoint_id=? and latest.lifecycle_state='started'
        """, Long.class, endpointId);
    return active == null ? 0 : active;
  }

  private long count(String sql, Object... args) {
    Long value = jdbc.queryForObject(sql, Long.class, args);
    return value == null ? 0 : value;
  }

  private void lock(List<String> resources) {
    resources.stream().distinct().sorted().forEach(resource -> jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))", resultSet -> {
          while (resultSet.next()) { /* consume the void result */ }
        }, "dreamspace:generation:concurrency:" + resource));
  }
}
