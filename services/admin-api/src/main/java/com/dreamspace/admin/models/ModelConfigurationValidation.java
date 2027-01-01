package com.dreamspace.admin.models;

import java.net.URI;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Validates configuration without contacting providers or including secrets in validation errors. */
final class ModelConfigurationValidation {
  private ModelConfigurationValidation() {}

  static String text(String value, int max, String field) {
    if (value == null || value.isBlank() || value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
      throw bad(field + "不能为空、超长或包含控制字符");
    }
    return value.trim();
  }

  static String code(String value, String field) {
    String result = text(value, 64, field);
    if (!result.matches("[A-Za-z0-9][A-Za-z0-9_-]*")) throw bad(field + "仅支持字母、数字、下划线和连字符");
    return result;
  }

  static String protocol(String value) {
    if (value == null || !Set.of("openai_images", "xai_images", "custom").contains(value)) {
      throw bad("请求协议无效或尚未接入");
    }
    return value;
  }

  static String role(String value) {
    if (!"primary".equals(value) && !"backup".equals(value)) throw bad("节点必须是主节点或备用节点");
    return value;
  }

  static String baseUrl(String value) {
    String url = text(value, 2048, "API 地址");
    try {
      URI uri = URI.create(url);
      // Credentials belong only in the encrypted API Key field, never the URL or query string.
      if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null
          || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawUserInfo()!=null
          || uri.getRawQuery()!=null || uri.getRawFragment()!=null) throw new IllegalArgumentException();
    } catch (IllegalArgumentException malformed) {
      throw bad("API 地址必须是合法的 HTTP 或 HTTPS Base URL，不能包含账号、查询参数或片段");
    }
    return url.replaceAll("/+$", "");
  }

  static int timeout(Integer value) {
    int result = value == null ? 30000 : value;
    if (result < 1000 || result > 300000) throw bad("超时时间须为 1～300 秒");
    return result;
  }

  static int retries(Integer value) {
    int result = value == null ? 1 : value;
    if (result < 0 || result > 5) throw bad("最大重试次数须为 0～5");
    return result;
  }

  static String apiKey(String value) {
    if (value == null || value.isBlank()) return null;
    if (value.length() > 8192 || value.chars().anyMatch(Character::isISOControl)) throw bad("API Key 格式无效");
    return value.trim();
  }

  static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
