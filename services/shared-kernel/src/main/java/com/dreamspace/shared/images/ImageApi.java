package com.dreamspace.shared.images;

import java.net.URI;
import java.util.regex.Pattern;

/** Only generation endpoints use this rule, never result downloads, video or AI tags. */
public final class ImageApi {
  private ImageApi() {}
  private static final Pattern VERSION = Pattern.compile("(?i)/v[0-9]+(?:\\.[0-9]+)?(?:(?:alpha|beta)[0-9]*)?$");
  private static final Pattern OPERATION = Pattern.compile("(?i)/(?:images/(?:generations|edits)|[^/]*:generateContent)(?:/.*)?$");

  public static String base(String url) {
    if (url == null || url.isBlank()) return "";
    String raw = url.strip().replaceAll("/+$", "");
    URI uri = URI.create(raw);
    String path = uri.getRawPath();
    if (uri.getHost()==null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
        || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null
        || !uri.equals(uri.normalize()) || OPERATION.matcher(uri.getPath()).find()
        || uri.getPort()==0 || uri.getPort()>65535 || uri.getPath().matches("(?i).*/v1/v1(?:/.*)?$"))
      throw new IllegalArgumentException("Expected an image API base address");
    String scheme=uri.getScheme().toLowerCase(java.util.Locale.ROOT);
    int port=uri.getPort();
    String suffix=port==-1 || port==("https".equals(scheme)?443:80) ? "" : ":"+port;
    String origin=scheme+"://"+uri.getHost().toLowerCase(java.util.Locale.ROOT)+suffix;
    return origin + path + (VERSION.matcher(path).find() ? "" : "/v1");
  }

  public static boolean same(String left, String right) {
    if (java.util.Objects.equals(left,right)) return true;
    try { return base(left).equals(base(right)); }
    catch (IllegalArgumentException invalid) { return false; }
  }

  public static URI endpoint(String url, String operation) {
    String prefix=base(url);
    if (prefix.isEmpty()) throw new IllegalArgumentException("Image API address required");
    // The SAPI relay advertises the native Gemini image operation under v1beta.
    // Its OpenAI image operations and other gateways keep their own API version.
    if ("https://sapi.nyro.lol/v1".equals(prefix)
        && operation.startsWith("/models/") && operation.endsWith(":generateContent"))
      prefix="https://sapi.nyro.lol/v1beta";
    return URI.create(prefix + operation);
  }
}
