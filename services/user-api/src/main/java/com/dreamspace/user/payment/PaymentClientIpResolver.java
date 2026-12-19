package com.dreamspace.user.payment;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/** Resolves a client IP only from direct connections or explicitly trusted reverse proxies. */
final class PaymentClientIpResolver {
  private final List<Cidr> trustedProxies;

  PaymentClientIpResolver(String configuredCidrs) {
    var parsed = new ArrayList<Cidr>();
    if (configuredCidrs != null && !configuredCidrs.isBlank()) {
      for (String entry : configuredCidrs.split(",", -1)) {
        String value = entry.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("Trusted payment proxy CIDR is empty");
        parsed.add(Cidr.parse(value));
      }
    }
    trustedProxies = List.copyOf(parsed);
  }

  String resolve(HttpServletRequest request) {
    String remote = request.getRemoteAddr();
    if (!isTrusted(remote)) return remote;

    Enumeration<String> values = request.getHeaders("X-Real-IP");
    if (values == null || !values.hasMoreElements()) return remote;
    String value = values.nextElement();
    if (values.hasMoreElements() || value == null || value.length() > 64) return remote;
    try {
      return normalize(value.trim());
    } catch (IllegalArgumentException invalid) {
      // A malformed proxy header is ignored; WeChat H5's public-IP validation then fails closed.
      return remote;
    }
  }

  private boolean isTrusted(String value) {
    final byte[] address;
    try {
      address = parseAddress(value);
    } catch (IllegalArgumentException invalid) {
      return false;
    }
    return trustedProxies.stream().anyMatch(cidr -> cidr.contains(address));
  }

  private static String normalize(String value) {
    try {
      return InetAddress.getByAddress(parseAddress(value)).getHostAddress();
    } catch (Exception impossible) {
      throw new IllegalArgumentException("Not an IP address", impossible);
    }
  }

  private static byte[] parseAddress(String value) {
    if (value == null || value.isBlank() || !value.matches("(?i)[0-9a-f:.]+")) {
      throw new IllegalArgumentException("Not an IP address");
    }
    if (value.indexOf(':') < 0) {
      String[] octets = value.split("\\.", -1);
      if (octets.length != 4) throw new IllegalArgumentException("Not an IPv4 address");
      byte[] result = new byte[4];
      for (int i = 0; i < octets.length; i++) {
        if (octets[i].isEmpty() || octets[i].length() > 3 || (octets[i].length() > 1 && octets[i].charAt(0) == '0')) {
          throw new IllegalArgumentException("Not an IPv4 address");
        }
        int part;
        try { part = Integer.parseInt(octets[i]); }
        catch (NumberFormatException invalid) { throw new IllegalArgumentException("Not an IPv4 address", invalid); }
        if (part > 255) throw new IllegalArgumentException("Not an IPv4 address");
        result[i] = (byte) part;
      }
      return result;
    }
    try {
      byte[] result = InetAddress.getByName(value).getAddress();
      if (result.length != 16) throw new IllegalArgumentException("Not an IPv6 address");
      return result;
    } catch (IllegalArgumentException invalid) {
      throw invalid;
    } catch (Exception invalid) {
      throw new IllegalArgumentException("Not an IP address", invalid);
    }
  }

  private record Cidr(byte[] network, int prefix) {
    private static Cidr parse(String value) {
      String[] parts = value.split("/", -1);
      if (parts.length > 2) throw new IllegalArgumentException("Invalid trusted payment proxy CIDR");
      byte[] address = parseAddress(parts[0]);
      int maxPrefix = address.length * 8;
      int prefix = maxPrefix;
      if (parts.length == 2) {
        try {
          prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException invalid) {
          throw new IllegalArgumentException("Invalid trusted payment proxy CIDR", invalid);
        }
      }
      if (prefix < 0 || prefix > maxPrefix) throw new IllegalArgumentException("Invalid trusted payment proxy CIDR");
      return new Cidr(address, prefix);
    }

    private boolean contains(byte[] address) {
      if (address.length != network.length) return false;
      int wholeBytes = prefix / 8;
      int remainingBits = prefix % 8;
      for (int i = 0; i < wholeBytes; i++) if (address[i] != network[i]) return false;
      if (remainingBits == 0) return true;
      int mask = 0xff << (8 - remainingBits);
      return ((address[wholeBytes] & 0xff) & mask) == ((network[wholeBytes] & 0xff) & mask);
    }
  }
}
