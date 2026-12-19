package com.dreamspace.shared.operations;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Best-effort evidence for scheduled work. It never changes the job result. */
public final class OperationsJobRunRecorder {
  private final JdbcTemplate jdbc;
  private final String service;
  private final String instanceId;

  public OperationsJobRunRecorder(JdbcTemplate jdbc, String service) {
    this.jdbc = jdbc;
    this.service = service == null || service.isBlank() ? "service" : service;
    this.instanceId = this.service + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
  }

  public static OperationsJobRunRecorder disabled() { return new OperationsJobRunRecorder(null, "service"); }

  public void run(String jobName, Runnable work) {
    UUID id = UUID.randomUUID();
    OffsetDateTime started = OffsetDateTime.now(ZoneOffset.UTC);
    boolean recorded = false;
    if (jdbc != null) {
      try {
        jdbc.update("""
          insert into operations_job_runs(id,service_name,job_name,instance_id,started_at,status)
          values (?,?,?,?,?,'running')
          """, id, service, jobName, instanceId, started);
        recorded = true;
      } catch (DataAccessException ignored) { }
    }
    String status = "succeeded", error = null;
    try {
      work.run();
    } catch (RuntimeException | Error failure) {
      status = "failed";
      error = safeMessage(failure);
      throw failure;
    } finally {
      if (recorded) {
        long duration = Math.max(0, java.time.Duration.between(started, OffsetDateTime.now(ZoneOffset.UTC)).toMillis());
        try {
          jdbc.update("update operations_job_runs set finished_at=?,status=?,duration_ms=?,error_summary=? where id=?",
              OffsetDateTime.now(ZoneOffset.UTC), status, duration, error, id);
        } catch (DataAccessException ignored) { }
      }
    }
  }

  private static String safeMessage(Throwable failure) {
    String message = failure.getMessage();
    if (message == null || message.isBlank()) return failure.getClass().getSimpleName();
    return (failure.getClass().getSimpleName() + ": " + message).substring(0, Math.min(500, failure.getClass().getSimpleName().length() + 2 + message.length()));
  }
}
