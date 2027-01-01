package com.dreamspace.worker;

import com.dreamspace.shared.images.GptImage2Parameters;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;

/** Fetch public result URLs with no provider auth, cookies, proxy, or automatic redirects. */
final class PublicImageDownloader implements AutoCloseable {
  private static final int MAX_BYTES = GptImage2Parameters.MAX_REFERENCE_BYTES;
  private static final int MAX_REDIRECTS = 3;
  private static final Set<Integer> REDIRECTS = Set.of(301,302,303,307,308);
  private final ImageDnsResolver resolver = new ImageDnsResolver();
  private final CloseableHttpClient client;

  PublicImageDownloader() {
    client = HttpClients.custom()
      .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
          // The resolver checked here is the one used to connect. A separate
          // preflight lookup alone would leave a gap between DNS check and use.
          .setDnsResolver(resolver)
          .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(5)).build())
          .setMaxConnTotal(64).setMaxConnPerRoute(24).build())
      .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().disableContentCompression()
      .build();
  }

  PublicImageDownloader(CloseableHttpClient client) { this.client=client; }

  private final java.util.concurrent.ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(r -> {
    var thread=new Thread(r,"image-download-deadlines"); thread.setDaemon(true); return thread;
  });

  byte[] download(URI initial,int timeoutMs) throws IOException {
    long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.min(30_000,timeoutMs));
    URI current=initial;
    for (int redirect=0;redirect<=MAX_REDIRECTS;redirect++) {
      requirePublicUrl(current);
      long remaining=deadline-System.nanoTime();
      if (remaining<=0) throw new IOException("image_download_timeout");
      var get=new HttpGet(current);
      get.setConfig(RequestConfig.custom().setAuthenticationEnabled(false)
          .setConnectionRequestTimeout(Timeout.of(remaining,TimeUnit.NANOSECONDS))
          .setResponseTimeout(Timeout.of(remaining,TimeUnit.NANOSECONDS)).build());
      var timer=deadlines.schedule(get::cancel,remaining,TimeUnit.NANOSECONDS);
      try (var response=client.executeOpen(null,get,null)) {
        int status=response.getCode();
        if (REDIRECTS.contains(status) && redirect<MAX_REDIRECTS) {
          var location=response.getFirstHeader("Location");
          if (location==null || location.getValue().isBlank()) throw new IOException("image_redirect_missing_location");
          current=current.resolve(location.getValue());
          continue;
        }
        if (status!=200) throw new IOException("image_download_http_"+status);
        var body=response.getEntity();
        if (body==null || body.getContentLength()>MAX_BYTES) throw new IOException("image_download_size");
        byte[] bytes=body.getContent().readNBytes(MAX_BYTES+1);
        if (bytes.length==0 || bytes.length>MAX_BYTES) throw new IOException("image_download_size");
        return bytes;
      } finally { timer.cancel(false); }
    }
    throw new IOException("image_download_redirect_limit");
  }

  static void requirePublicUrl(URI uri) throws IOException {
    String host=uri.getHost();
    // Signed result URLs use a fully qualified DNS name over standard HTTPS.
    if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo()!=null || uri.getRawFragment()!=null
        || uri.getPort()!=-1 && uri.getPort()!=443 || host==null || host.length()>253
        || !host.matches("(?i)[a-z0-9-]+(?:[.][a-z0-9-]+)*[.][a-z0-9-]*[a-z][a-z0-9-]*"))
      throw new IOException("image_download_url_not_public_https");
  }

  static boolean publicAddress(InetAddress ip) {
    byte[] a=ip.getAddress();
    int x=a[0]&255,y=a[1]&255,z=a[2]&255;
    if (a.length==4) {
      return x!=0 && x!=10 && x!=127 && !(x==100 && y>=64 && y<128)
          && !(x==169 && y==254) && !(x==172 && y>=16 && y<32)
          && !(x==192 && (y==168 || y==0 && (z==0 || z==2) || y==88 && z==99))
          && !(x==198 && (y==18 || y==19 || y==51 && z==100)) && !(x==203 && y==0 && z==113) && x<224;
    }
    // Globally routed unicast only. Exclude special-purpose and tunneling blocks.
    return (x&224)==32 && !(x==32 && y==1 && (z<=1 || z==13 && (a[3]&255)==184))
        && !(x==32 && y==2) && !(x==63 && y==255 && z<16);
  }

  @Override public void close() throws IOException {
    deadlines.shutdownNow();
    resolver.close();
    client.close();
  }
}
