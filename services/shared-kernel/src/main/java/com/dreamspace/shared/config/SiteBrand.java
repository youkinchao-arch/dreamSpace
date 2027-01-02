package com.dreamspace.shared.config;

/** Display names only: keep installed systems' configuration keys and identifiers stable. */
public final class SiteBrand {
  public static final String NAME = "梦貘 AI";

  private SiteBrand() {}

  public static String displayName(String configured, String fallback) {
    String name = configured == null ? "" : configured.strip();
    if (name.isBlank() || name.equals("造梦空间") || name.equalsIgnoreCase("Dream Space")
        || name.equalsIgnoreCase("DreamSpace") || name.equalsIgnoreCase("dream-space")) {
      return fallback;
    }
    return name;
  }
}
