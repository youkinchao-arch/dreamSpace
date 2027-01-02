package com.dreamspace.shared.video;

import com.dreamspace.shared.security.PublicAddress;
import com.dreamspace.shared.security.PublicDns;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Validate only the host. Neither server reads the external file, redirects, path or query over HTTP. */
public final class VideoMaterialLink {
  private VideoMaterialLink() {}
  public static final String ACCESS="/api/user/generation/video-materials/access/";
  private static final SecureRandom RANDOM=new SecureRandom();
  private static final Semaphore LOOKUPS=new Semaphore(48);
  private static final Set<String> RESERVED=Set.of("localhost","internal","lan","home","local","invalid","test","onion","arpa","localdomain");

  public static String check(String value) {
    if (value==null || value.length()>4096 || !value.matches("[!-~]+")) throw new IllegalArgumentException();
    URI uri;
    try { uri=URI.create(value); }
    catch (IllegalArgumentException e) { throw new IllegalArgumentException(); }
    String host=uri.getHost();
    if (!"https".equalsIgnoreCase(uri.getScheme()) || host==null || host.length()>253
        || uri.getRawUserInfo()!=null || uri.getRawFragment()!=null || uri.getRawAuthority().endsWith(":")
        || uri.getPort()!=-1 && uri.getPort()!=443 || uri.getRawPath().length()<2
        || !host.matches("(?i)[a-z0-9-]+(?:[.][a-z0-9-]+)*[.][a-z][a-z0-9-]*")
        || value.matches("(?i).*%(?:0[0-9a-f]|1[0-9a-f]|7f|5c).*"))
      throw new IllegalArgumentException();
    host=host.toLowerCase(Locale.ROOT);
    if (RESERVED.contains(host.substring(host.lastIndexOf('.')+1))) throw new IllegalArgumentException();
    return host;
  }

  public static String origin(String site) {
    if (site==null || site.isBlank()) return "";
    try {
      var uri=URI.create(site);
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
          || uri.getRawQuery()!=null || uri.getRawFragment()!=null || !Set.of("","/").contains(uri.getPath()))
        return "";
      return "https://"+check("https://"+uri.getRawAuthority()+"/check");
    } catch (IllegalArgumentException badOrigin) { return ""; }
  }

  // A user-supplied public media domain may resolve through a local synthetic DNS proxy.
  // Never forward its path, query, or a private/mixed answer to external name services.
  private static class Fallback {
    static final java.net.http.HttpClient DNS=PublicDns.client();
  }

  static boolean publicHost(InetAddress[] addresses, Callable<Boolean> confirm) throws Exception {
    if (addresses.length==0) return false;
    if (Arrays.stream(addresses).allMatch(PublicAddress::allowed)) return true;
    return Arrays.stream(addresses).allMatch(PublicDns::synthetic) && confirm.call();
  }

  // Bound the time spent waiting on the system resolver. A stalled lookup still holds its own permit.
  public static void requirePublic(Collection<String> links) {
    if (links.isEmpty()) return;
    var hosts=links.stream().map(VideoMaterialLink::check).distinct().toList();
    var executor=Executors.newVirtualThreadPerTaskExecutor();
    try {
      var checks=new ArrayList<Future<Boolean>>();
      for (var host:hosts) {
        checks.add(executor.submit(()->{
          if (!LOOKUPS.tryAcquire()) return false;
          try {
            var addresses=InetAddress.getAllByName(host);
            return publicHost(addresses,()->{
              var google=executor.submit(()->PublicDns.google(Fallback.DNS,host));
              var other=PublicDns.cloudflare(Fallback.DNS,host);
              return !Collections.disjoint(google.get(),other);
            });
          } finally { LOOKUPS.release(); }
        }));
      }
      long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
      for (var future:checks)
        if (!future.get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS)) throw new IllegalArgumentException();
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalArgumentException();
    } catch (ExecutionException | TimeoutException invalid) { throw new IllegalArgumentException(); }
    finally { executor.shutdownNow(); }
  }

  public static String token() {
    byte[] bytes=new byte[32];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static String hash(String token) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
