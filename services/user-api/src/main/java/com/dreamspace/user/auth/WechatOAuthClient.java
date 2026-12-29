package com.dreamspace.user.auth;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Only the server contacts the token endpoint. No profile, access token or refresh token is retained. */
@Component
final class WechatOAuthClient {
  private static final String AUTHORIZE = "https://open.weixin.qq.com/connect/";
  private static final String EXCHANGE = "https://api.weixin.qq.com/sns/oauth2/access_token";
  private static final Pattern SUBJECT = Pattern.compile("[A-Za-z0-9_-]{1,128}");
  private static final int MAX_RESPONSE_BYTES = 16 * 1024;
  private final ObjectReader responseReader;
  private final Exchange exchange;

  interface Exchange { byte[] get(URI target) throws IOException; }

  @Autowired WechatOAuthClient(ObjectMapper json) { this(json, WechatOAuthClient::request); }
  WechatOAuthClient(ObjectMapper json, Exchange exchange) {
    // Only one unambiguous provider response may identify the account.
    this.responseReader = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    this.exchange = exchange;
  }

  enum Channel {
    WEBSITE("qrconnect", "snsapi_login"),
    SERVICE("oauth2/authorize", "snsapi_userinfo");

    final String path;
    final String scope;
    Channel(String path, String scope) { this.path = path; this.scope = scope; }
  }

  record Subject(String openId, String unionId) {
    @Override public String toString() { return "Subject[redacted]"; }
  }

  static String authorizationUrl(Channel channel, String appId, String callback, String state, boolean english) {
    return AUTHORIZE + channel.path + "?appid=" + encode(appId) + "&redirect_uri=" + encode(callback)
        + "&response_type=code&scope=" + channel.scope + "&state=" + state
        + (english && channel == Channel.WEBSITE ? "&lang=en" : "") + "#wechat_redirect";
  }

  Subject identify(String appId, String secret, String code) {
    if (code == null || !code.matches("[a-zA-Z0-9._~-]{1,512}")) throw new Unavailable();
    try {
      URI target = URI.create(EXCHANGE + "?appid=" + encode(appId) + "&secret=" + encode(secret)
          + "&code=" + encode(code) + "&grant_type=authorization_code");
      byte[] bytes = exchange.get(target);
      if (bytes == null || bytes.length > MAX_RESPONSE_BYTES) throw new Unavailable();
      JsonNode result = responseReader.readTree(bytes);
      if (result == null || !result.isObject() || result.has("errcode")
          || !result.path("access_token").isTextual() || result.path("access_token").textValue().isBlank())
        throw new Unavailable();
      String open = result.path("openid").textValue();
      String union = result.path("unionid").textValue();
      if (open == null || !SUBJECT.matcher(open).matches()
          || (result.has("unionid") && (union == null || !SUBJECT.matcher(union).matches())))
        throw new Unavailable();
      return new Subject(open,union);
    } catch (IOException | RuntimeException failure) {
      // Transport and parser exceptions may include a credential-bearing URI or payload.
      throw new Unavailable();
    }
  }

  private static byte[] request(URI target) throws IOException {
    HttpsURLConnection connection = (HttpsURLConnection) target.toURL().openConnection();
    try {
      connection.setConnectTimeout(4000);
      connection.setReadTimeout(6000);
      connection.setInstanceFollowRedirects(false);
      connection.setUseCaches(false);
      connection.setRequestProperty("Accept", "application/json");
      if (connection.getResponseCode() != 200) throw new Unavailable();
      try (var body = connection.getInputStream()) {
        return body.readNBytes(MAX_RESPONSE_BYTES + 1);
      }
    } finally { connection.disconnect(); }
  }

  private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
  static final class Unavailable extends RuntimeException {}
}
