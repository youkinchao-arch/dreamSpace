package com.dreamspace.worker;

import com.dreamspace.shared.security.PublicDns;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.apache.hc.client5.http.DnsResolver;

/** Resolve and validate the addresses actually passed to the socket, never the URL or signature. */
final class ImageDnsResolver implements DnsResolver, AutoCloseable {
  @FunctionalInterface interface SystemLookup { InetAddress[] lookup(String host) throws UnknownHostException; }
  @FunctionalInterface interface PublicLookup { Set<InetAddress> lookup(String host) throws Exception; }

  private static final Set<String> RELAY_IMAGE_HOSTS = Set.of("api.image2pro.top","img.iooiooi.us");
  private final SystemLookup system;
  private final PublicLookup first;
  private final PublicLookup second;
  private final HttpClient dns;

  ImageDnsResolver() {
    dns = PublicDns.client();
    system = InetAddress::getAllByName;
    first = host -> PublicDns.google(dns,host);
    second = host -> PublicDns.cloudflare(dns,host);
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
    // Only observed public relay CDNs are eligible. Never disclose arbitrary/split DNS names
    // to external services, or fall back for a private, loopback or mixed answer.
    if (!RELAY_IMAGE_HOSTS.contains(host.toLowerCase(Locale.ROOT)) || !Arrays.stream(addresses).allMatch(PublicDns::synthetic))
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

  @Override public void close() { if (dns != null) dns.shutdownNow(); }
}
