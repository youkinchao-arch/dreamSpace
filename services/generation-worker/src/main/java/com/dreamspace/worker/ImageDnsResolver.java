package com.dreamspace.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.DnsResolver;

/** Resolve and validate the addresses actually passed to the socket, never the URL or signature. */
final class ImageDnsResolver implements DnsResolver, AutoCloseable {
  @FunctionalInterface interface SystemLookup { InetAddress[] lookup(String host) throws UnknownHostException; }
  @FunctionalInterface interface PublicLookup { Set<InetAddress> lookup(String host) throws Exception; }

  private static final ObjectMapper JSON = new ObjectMapper();
  private final SystemLookup system;
  private final PublicLookup first;
  private final PublicLookup second;
  private final HttpClient dns;

  ImageDnsResolver() {
    dns = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(2)).build();
    system = InetAddress::getAllByName;
    first = host -> query("https://dns.google/resolve", host);
    second = host -> query("https://cloudflare-dns.com/dns-query", host);
  }

  ImageDnsResolver(SystemLookup system, PublicLookup first, PublicLookup second) {
    this.system = system;
    this.first = first;
    this.second = second;
    dns = null;
  }

  @Override public InetAddress[] resolve(String host) throws UnknownHostException {
    var addresses = system.lookup(host);
    if (addresses.length == 0) throw new UnknownHostException("empty_image_dns");
    if (Arrays.stream(addresses).allMatch(PublicImageDownloader::publicAddress)) return addresses;
    // Only the observed public relay CDN is eligible. Never disclose arbitrary/split DNS names
    // to external services, or fall back for a private, loopback or mixed answer.
    if (!"api.image2pro.top".equalsIgnoreCase(host) || !Arrays.stream(addresses).allMatch(ImageDnsResolver::virtual))
      throw new UnknownHostException("non_public_image_host");
    try {
      var common = new LinkedHashSet<>(first.lookup(host));
      var other = second.lookup(host);
      if (common.stream().allMatch(PublicImageDownloader::publicAddress)
          && other.stream().allMatch(PublicImageDownloader::publicAddress)) {
        common.retainAll(other);
        if (!common.isEmpty()) return common.toArray(InetAddress[]::new);
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    } catch (Exception unavailable) { /* Fail closed, without logging DNS response data. */ }
    throw new UnknownHostException("unverified_virtual_image_host");
  }

  @Override public String resolveCanonicalHostname(String host) { return host; }

  private static boolean virtual(InetAddress address) {
    byte[] bytes = address.getAddress();
    return bytes.length == 4 && (bytes[0] & 255) == 198 && (bytes[1] == 18 || bytes[1] == 19);
  }

  private Set<InetAddress> query(String base, String host) throws Exception {
    var request = HttpRequest.newBuilder(URI.create(base + "?name=" + host + "&type=A"))
        .timeout(Duration.ofSeconds(3)).header("Accept", "application/dns-json").GET().build();
    var pending = dns.sendAsync(request, info -> new BoundedEnvelope());
    try {
      var result = pending.get(3, TimeUnit.SECONDS);
      if (result.statusCode() != 200) throw new IOException();
      return answers(host, JSON.readTree(result.body()));
    } finally { pending.cancel(true); }
  }

  static Set<InetAddress> answers(String host, JsonNode body) throws IOException {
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
      if (!PublicImageDownloader.publicAddress(address)) throw new IOException();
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

  @Override public void close() { if (dns != null) dns.shutdownNow(); }
}
