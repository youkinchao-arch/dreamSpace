package com.dreamspace.host;

import com.dreamspace.shared.queue.QueueProperties;
import com.dreamspace.shared.queue.StreamPublisher;
import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Run only with the disposable loopback Redis in the deployment tests. */
public final class CheckWorkers {
  private static final String NAME = "generation-worker";
  static void check(boolean ok, String reason) {
    if (!ok) throw new AssertionError(reason);
  }

  public static void main(String[] args) throws Exception {
    int port = Integer.parseInt(args[0]);
    check(port > 1024 && port != 6379, "Use a disposable Redis on a separate port");
    var factory = new LettuceConnectionFactory("127.0.0.1", port);
    factory.afterPropertiesSet();
    try {
      var redis = new StringRedisTemplate(factory);
      var p = new QueueProperties("ds:check:" + UUID.randomUUID(), "workers", 1, 2);
      var host = new HostRuntime();
      var a = UUID.randomUUID();
      var b = UUID.randomUUID();
      var sender = new StreamPublisher(redis, p);
      var first = host.hostStreams(redis, p, a);
      var second = host.hostStreams(redis, p, b);
      var leaseA = host.hostLease(redis, p, a);
      var leaseB = host.hostLease(redis, p, b);
      var early = sender.publish("early", "check", "{}");
      first.ensureConsumerGroup();
      second.ensureConsumerGroup();
      var holdA = leaseA.acquire(NAME);
      var holdB = leaseB.acquire(NAME);
      check(holdA.acquired() && holdB.acquired() && !leaseA.acquire(NAME).acquired(), "independent leases");
      check(leaseA.release(holdA) && leaseB.release(holdB), "release only by owner");
      check(first.read(NAME).getFirst().getId().equals(early), "backlog before group");
      var fresh = sender.publish("fresh", "check", "{}");
      check(second.read(NAME).getFirst().getId().equals(fresh), "distinct consumers");
      second.ack(fresh);
      check(second.readPending(NAME).isEmpty(), "active consumer cannot be stolen");
      Thread.sleep(1100);
      var heartbeat = leaseA.acquire(NAME);
      check(heartbeat.acquired() && leaseA.release(heartbeat), "refresh active owner");
      check(second.readPending(NAME).isEmpty(), "long job with heartbeat");
      Thread.sleep(1100);
      check(second.readPending(NAME).getFirst().getId().equals(early), "offline takeover");
      check(sender.readPending(NAME + "-" + a).isEmpty(), "previous owner is empty");
      second.ack(early);
      // Place a legacy entry behind a page of still-live records.
      for (int i = 0; i < 34; i++) sender.publish("live-" + i, "check", "{}");
      for (int i = 0; i < 17; i++) sender.read("live");
      var legacy = sender.publish("legacy", "check", "{}");
      sender.read(NAME);
      Thread.sleep(1100);
      redis.opsForValue().set(HostRuntime.heartbeat(p, "live"), "1", Duration.ofSeconds(30));
      for (int i = 0; i < 4; i++) ((HostRuntime.NodeStreams) first).recover(NAME + "-" + a);
      check(sender.readPending(NAME + "-" + a).getFirst().getId().equals(legacy), "page past live owners");
      first.ack(legacy);
      check(redis.opsForStream().pending(p.stream(), p.consumerGroup()).getTotalPendingMessages() == 34,
          "only completed messages were acknowledged");
      var rotation = new QueueProperties("ds:rotation:" + UUID.randomUUID(), "workers", 1, 4);
      var rotating = host.hostStreams(redis, rotation, a);
      rotating.ensureConsumerGroup();
      rotating.publish("first", "check", "{}");
      var later = rotating.publish("second", "check", "{}");
      rotating.read(NAME);
      rotating.readPending(NAME);
      rotating.readPending(NAME); // Give new work an opportunity between pending pages.
      check(rotating.readPending(NAME).getFirst().getId().equals(later), "deferred head cannot block later work");
      var bad = new QueueProperties("ds:wrong-type:" + UUID.randomUUID(), "workers", 1, 2);
      redis.opsForValue().set(bad.stream(), "not a stream", Duration.ofSeconds(5));
      try {
        host.hostStreams(redis, bad, a).ensureConsumerGroup();
        throw new AssertionError("only BUSYGROUP may be ignored");
      } catch (org.springframework.dao.DataAccessException expected) { }
      System.out.println("PASS Redis leases, backlog, owner heartbeat, takeover, legacy paging and errors");
    } finally {
      factory.destroy();
    }
  }
}
