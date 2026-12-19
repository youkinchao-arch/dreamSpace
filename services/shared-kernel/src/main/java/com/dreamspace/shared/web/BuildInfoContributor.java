package com.dreamspace.shared.web;

import java.time.Instant;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

@Component
public class BuildInfoContributor implements InfoContributor {
  private final Instant startedAt = Instant.now();
  public void contribute(Info.Builder builder) {
    builder.withDetail("service", "dream-space").withDetail("java", Runtime.version().feature())
        .withDetail("startedAt", startedAt.toString());
  }
}
