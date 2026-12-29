package com.dreamspace.shared.security;

import java.net.URI;

/** Shared by the management display and the authorization client. Never derived from request headers. */
public final class WechatLoginOrigin {
  public static final String CALLBACK = "/api/user/auth/wechat/callback";

  private WechatLoginOrigin() {}

  public static String callback(String publicUrl) {
    if (publicUrl == null || publicUrl.isBlank()) return "";
    try {
      URI uri = URI.create(publicUrl);
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
          || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
          || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
          || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) return "";
      String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
      int port = uri.getPort();
      return "https://" + host + (port == -1 || port == 443 ? "" : ":" + port) + CALLBACK;
    } catch (IllegalArgumentException invalid) {
      return "";
    }
  }
}
