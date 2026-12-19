package com.dreamspace.user.payment;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

class PaymentClientIpResolverTest {
  @Test void ignoresForwardedAddressesFromUntrustedPeers() {
    var resolver = new PaymentClientIpResolver("127.0.0.1/32");
    var request = request("198.51.100.9", "1.2.3.4");
    assertEquals("198.51.100.9", resolver.resolve(request));
  }

  @Test void acceptsSingleRealIpOnlyFromConfiguredProxyCidr() {
    var resolver = new PaymentClientIpResolver("127.0.0.0/8,10.10.4.0/24");
    assertEquals("1.2.3.4", resolver.resolve(request("10.10.4.8", "1.2.3.4")));
    assertEquals("10.10.5.8", resolver.resolve(request("10.10.5.8", "1.2.3.4")));
  }

  @Test void rejectsAmbiguousInvalidAndDuplicateHeadersByFallingBackToProxyAddress() {
    var resolver = new PaymentClientIpResolver("127.0.0.1");
    assertEquals("127.0.0.1", resolver.resolve(request("127.0.0.1", "1.2.3.4, 5.6.7.8")));
    assertEquals("127.0.0.1", resolver.resolve(request("127.0.0.1", "not-an-ip")));
    var duplicate = request("127.0.0.1", "1.2.3.4");
    duplicate.addHeader("X-Real-IP", "5.6.7.8");
    assertEquals("127.0.0.1", resolver.resolve(duplicate));
  }

  @Test void supportsIpv6AddressesAndCidrRanges() {
    var resolver = new PaymentClientIpResolver("2001:db8:abcd::/48");
    assertEquals("2001:db8:abcd:0:0:0:0:2", resolver.resolve(request("2001:db8:abcd::1", "2001:db8:abcd::2")));
  }

  @Test void invalidProxyConfigurationFailsFast() {
    assertThrows(IllegalArgumentException.class, () -> new PaymentClientIpResolver("127.0.0.1/99"));
    assertThrows(IllegalArgumentException.class, () -> new PaymentClientIpResolver("127.0.0.1,,10.0.0.0/8"));
  }

  private static MockHttpServletRequest request(String remote, String realIp) {
    var request = new MockHttpServletRequest();
    request.setRemoteAddr(remote);
    if (realIp != null) request.addHeader("X-Real-IP", realIp);
    return request;
  }
}
