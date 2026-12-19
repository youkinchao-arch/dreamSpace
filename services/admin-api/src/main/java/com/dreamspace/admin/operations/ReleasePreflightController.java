package com.dreamspace.admin.operations;

import java.nio.file.Path;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReleasePreflightController {
  private final ReleasePreflight preflight;
  private final JdbcTemplate jdbc;

  public ReleasePreflightController(JdbcTemplate jdbc,
      @Value("${dream-space.release.workspace:.}") String workspace,
      @Value("${dream-space.release.manifest:.runtime/release-manifest.json}") String manifest) {
    this.jdbc = jdbc;
    this.preflight = new ReleasePreflight(Path.of(workspace), Path.of(manifest));
  }

  @GetMapping("/api/admin/operations/release-preflight")
  public Map<String, Object> snapshot() { return preflight.snapshot(jdbc); }
}
