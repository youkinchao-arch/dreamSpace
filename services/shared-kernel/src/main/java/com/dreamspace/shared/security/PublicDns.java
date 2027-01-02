package com.dreamspace.shared.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import com.dreamspace.shared.http.BoundedEnvelope;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Sends only the host, never a media URL. Use only after an all-synthetic OS response. */
public final class PublicDns {
  private PublicDns() {}
  private static final ObjectMapper JSON = new ObjectMapper();

  public static boolean synthetic(InetAddress address) {
    byte[] bytes = address.getAddress();
    return bytes.length == 4 && (bytes[0] & 255) == 198 && (bytes[1] == 18 || bytes[1] == 19);
  }

  public static Set<InetAddress> google(HttpClient dns, String host) throws Exception {
    return query(dns, "https://dns.google/resolve", host);
  }

  public static Set<InetAddress> cloudflare(HttpClient dns, String host) throws Exception {
    return query(dns, "https://cloudflare-dns.com/dns-query", host);
  }

  public static HttpClient client() {
    return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(2)).build();
  }

  private static Set<InetAddress> query(HttpClient dns, String base, String host) throws Exception {
    if (host.length()>253 || !host.matches("(?i)[a-z0-9.-]+")) throw new IOException();
    var request = HttpRequest.newBuilder(URI.create(base + "?name=" + host + "&type=A"))
        .timeout(Duration.ofSeconds(3)).header("Accept", "application/dns-json").GET().build();
    var pending = dns.sendAsync(request, info -> new BoundedEnvelope());
    try {
      var result = pending.get(3, TimeUnit.SECONDS);
      if (result.statusCode() != 200) throw new IOException();
      return answers(host, JSON.readTree(result.body()));
    } finally { pending.cancel(true); }
  }

  public static Set<InetAddress> answers(String host, JsonNode body) throws IOException {
    var question = body.path("Question");
    var answers = body.path("Answer");
    if (body.path("Status").asInt(-1) != 0 || body.path("TC").asBoolean() || !question.isArray()
        || question.size() != 1 || question.get(0).path("type").asInt() != 1
        || !host.equalsIgnoreCase(name(question.get(0).path("name")))
        || !answers.isArray() || answers.isEmpty() || answers.size() > 32) throw new IOException();
    var validNames = new LinkedHashSet<String>();
    validNames.add(host.toLowerCase(Locale.ROOT));
    var addresses = new LinkedHashSet<InetAddress>();
    for (var row : answers) {
      if (!validNames.contains(name(row.path("name")))) throw new IOException();
      if (row.path("type").asInt() == 5) {
        if (!validNames.add(name(row.path("data")))) throw new IOException();
        continue;
      }
      String value = row.path("data").asText();
      if (row.path("type").asInt() != 1 || !value.matches("[0-9]{1,3}([.][0-9]{1,3}){3}"))
        throw new IOException();
      // Parse literal A records. Never invoke the system resolver on a DNS response.
      byte[] bytes = new byte[4];
      String[] parts = value.split("[.]");
      for (int i = 0; i < 4; i++) {
        int part = Integer.parseInt(parts[i]);
        if (part > 255 || !Integer.toString(part).equals(parts[i])) throw new IOException();
        bytes[i] = (byte) part;
      }
      var address = InetAddress.getByAddress(bytes);
      if (!PublicAddress.allowed(address)) throw new IOException();
      addresses.add(address);
    }
    if (addresses.isEmpty()) throw new IOException();
    return addresses;
  }

  private static String name(JsonNode node) throws IOException {
    String value = node.asText("").toLowerCase(Locale.ROOT);
    if (value.endsWith(".")) value = value.substring(0, value.length() - 1);
    if (value.isEmpty() || value.length() > 253 || !value.matches("[a-z0-9.-]+")) throw new IOException();
    return value;
  }
}
