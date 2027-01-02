package com.dreamspace.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.dreamspace.shared.security.PublicDns;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ImageDnsResolverTest {
  private static final String CDN="api.image2pro.top";
  private static InetAddress ip(String value) throws UnknownHostException { return InetAddress.getByName(value); }

  @Test void onlyAllVirtualKnownCdnUsesTheIntersectionOfTwoPublicChecks() throws Exception {
    var real=ip("8.8.4.4");
    var calls=new AtomicInteger();
    ImageDnsResolver.PublicLookup publicDns=host -> {
      assertEquals(CDN,host);
      calls.incrementAndGet();
      return Set.of(real,ip("1.1.1.1"));
    };
    var verified=new ImageDnsResolver(host->new InetAddress[]{ip("198.19.5.8")},publicDns,host->Set.of(real));
    assertArrayEquals(new InetAddress[]{real},verified.resolve(CDN));
    assertThrows(UnknownHostException.class,()->verified.resolve("not-a-public-service.internal"));
    for (String value:new String[]{"127.0.0.1","10.0.0.1","169.254.169.254","192.168.1.8","::1","fc00::1","192.0.2.3"}) {
      var mixed=new ImageDnsResolver(host->new InetAddress[]{ip(value),ip("198.18.0.3"),real},publicDns,publicDns);
      assertThrows(UnknownHostException.class,()->mixed.resolve(CDN));
    }
    var normal=new ImageDnsResolver(host->new InetAddress[]{real},publicDns,publicDns);
    assertArrayEquals(new InetAddress[]{real},normal.resolve(CDN));
    assertEquals(1,calls.get());
  }

  @Test void gptRelayUsesTheSameExactHostAndVirtualRangeRules() throws Exception {
    var publicIp=ip("8.8.8.8");
    var resolver=new ImageDnsResolver(host->new InetAddress[]{ip("198.18.0.7")},
        host->Set.of(publicIp),host->Set.of(publicIp));
    assertArrayEquals(new InetAddress[]{publicIp},resolver.resolve("img.iooiooi.us"));
    for(String other:java.util.List.of("other.iooiooi.us","img.iooiooi.us.example","iooiooi.us"))
      assertThrows(UnknownHostException.class,()->resolver.resolve(other));
    var mixed=new ImageDnsResolver(host->new InetAddress[]{ip("198.18.0.7"),ip("10.0.0.1")},
        host->fail("unexpected lookup"),host->fail("unexpected lookup"));
    assertThrows(UnknownHostException.class,()->mixed.resolve("img.iooiooi.us"));
  }

  @Test void noAgreementUntrustedRecordOrDnsOutageFailsClosed() throws Exception {
    ImageDnsResolver.SystemLookup fake=host->new InetAddress[]{ip("198.18.0.8")};
    ImageDnsResolver.PublicLookup first=host->Set.of(ip("8.8.8.8"));
    for (var other:java.util.List.<ImageDnsResolver.PublicLookup>of(host->Set.of(ip("1.1.1.1")),
        host->Set.of(ip("8.8.8.8"),ip("192.168.0.1")),host->{throw new IOException("private");})) {
      var resolver=new ImageDnsResolver(fake,first,other);
      var error=assertThrows(UnknownHostException.class,()->resolver.resolve(CDN));
      assertEquals("dns_virtual",ImageDownloadFailure.code(error));
      assertFalse(error.toString().contains("private"));
    }
    for (String url:new String[]{"http://test.example/img","https://localhost/file","https://example.com:8443/a",
        "https://user@test.example/file","https://127.0.0.1/private","https://[::1]/private","https://test.example/a#private"})
      assertThrows(IOException.class,()->PublicImageDownloader.requirePublicUrl(URI.create(url)));
    assertEquals("http_403",ImageDownloadFailure.code(new IOException("image_download_http_403")));
  }

  @Test void onlyLiteralPublicAnswersBoundToTheExactQueryAreAccepted() throws Exception {
    var json=new ObjectMapper();
    String valid="""
        {"Status":0,"Question":[{"name":"api.image2pro.top.","type":1}],"Answer":[
        {"name":"api.image2pro.top","type":5,"data":"cdn.example."},
        {"name":"cdn.example","type":1,"data":"1.1.1.1"}]}
        """;
    assertEquals(Set.of(ip("1.1.1.1")),PublicDns.answers(CDN,json.readTree(valid)));
    for (String bad:java.util.List.of(valid.replace("1.1.1.1","127.0.0.1"),valid.replace("1.1.1.1","not-an-address"),
        valid.replace("1.1.1.1","08.0.0.1"),valid.replace("cdn.example.","other.example."),
        valid.replace("api.image2pro.top.","other.example."),valid.replace("Status\":0","Status\":2")))
      assertThrows(IOException.class,()->PublicDns.answers(CDN,json.readTree(bad)));
  }
}
