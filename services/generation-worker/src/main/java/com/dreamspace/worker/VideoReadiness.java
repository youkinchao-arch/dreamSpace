package com.dreamspace.worker;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Capability is local to a worker; a healthy peer must not make this worker claim media jobs. */
@Component
final class VideoReadiness {
  private static final org.slf4j.Logger log = LoggerFactory.getLogger(VideoReadiness.class);
  private final JdbcTemplate jdbc;
  private final VideoMedia media;
  private final UUID instance;
  private final java.util.concurrent.ScheduledExecutorService checks =
      Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("video-capability").factory());
  private volatile boolean ready;
  private boolean checked;

  VideoReadiness(JdbcTemplate jdbc, VideoMedia media) {
    this.jdbc = jdbc;
    this.media = media;
    String node = System.getenv("DS_NODE_ID");
    this.instance = node != null && node.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        ? UUID.fromString(node) : UUID.randomUUID();
  }

  boolean ready() { return ready; }

  @jakarta.annotation.PostConstruct
  void start() {
    // A slow or broken binary should never occupy the image queue scheduler.
    checks.scheduleWithFixedDelay(this::heartbeat, 0, 30, TimeUnit.SECONDS);
  }

  @jakarta.annotation.PreDestroy
  synchronized void stop() {
    checks.shutdownNow();
    ready = false;
    try {
      jdbc.update("delete from video_worker_capabilities where instance_id=?", instance);
    } catch (RuntimeException ignored) {
      log.warn("Video heartbeat will expire after 90 seconds");
    }
  }

  void heartbeat() {
    boolean available;
    try {
      media.probeTools();
      available = true;
    } catch (IOException | RuntimeException unavailable) {
      available = false;
    }
    try {
      record(available);
    } catch (RuntimeException unavailable) {
      ready = false;
      log.warn("Could not publish video processing capability");
    }
  }

  private synchronized void record(boolean available) {
    if (checks.isShutdown()) return;
    if (!available && (!checked || ready)) log.warn("Video processing paused: check FFmpeg, FFprobe and temporary space");
    if (!checked) jdbc.update("delete from video_worker_capabilities where checked_at < now()-interval '1 day'");
    jdbc.update("""
        insert into video_worker_capabilities(instance_id,ready,detail,supports_materials) values(?,?,?,true)
        on conflict(instance_id) do update set ready=excluded.ready,detail=excluded.detail,checked_at=now(),supports_materials=true
        """, instance, available, available ? "ready" : "media_tools_or_space");
    ready = available;
    checked = true;
  }
}
