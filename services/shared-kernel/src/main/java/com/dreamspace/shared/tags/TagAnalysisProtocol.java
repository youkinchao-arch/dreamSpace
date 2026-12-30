package com.dreamspace.shared.tags;

import java.net.URI;
import java.util.Optional;

/** Executable tag protocols only. A saved custom configuration is never sent over the wire. */
public enum TagAnalysisProtocol {
  CHAT("openai_chat", "/chat/completions"),
  RESPONSES("openai_responses", "/responses");

  private final String code;
  private final String suffix;

  TagAnalysisProtocol(String code, String suffix) {
    this.code = code;
    this.suffix = suffix;
  }

  public static Optional<TagAnalysisProtocol> find(String code) {
    for (var protocol : values()) {
      if (protocol.code.equals(code)) return Optional.of(protocol);
    }
    return Optional.empty();
  }

  /** Accept an origin, a proxy base including its version, or a matching full endpoint. */
  public URI endpoint(String baseUrl) {
    URI uri = URI.create(baseUrl.strip().replaceAll("/+$", ""));
    if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
        || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
        || uri.getPort() > 65535 || uri.getPort() == 0) {
      throw new IllegalArgumentException("Invalid API address");
    }
    String path = uri.getRawPath();
    for (var protocol : values()) {
      if (path.endsWith(protocol.suffix)) {
        if (protocol != this) throw new IllegalArgumentException("Endpoint and protocol differ");
        return uri;
      }
    }
    return URI.create(uri + (path.isEmpty() ? "/v1" : "") + suffix);
  }
}
