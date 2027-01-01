package com.dreamspace.worker;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;

/** No throwable message, hostname, response body or signed path leaves the transport. */
final class ImageDownloadFailure {
  private ImageDownloadFailure() {}

  static String code(Throwable error) {
    for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
      String msg = error.getMessage();
      if (error instanceof SSLException) return "tls";
      if (error instanceof UnknownHostException) {
        if ("non_public_image_host".equals(msg)) return "unsafe_host";
        return "unverified_virtual_image_host".equals(msg) ? "dns_virtual" : "dns";
      }
      if (error instanceof SocketTimeoutException || error instanceof HttpTimeoutException
          || error instanceof TimeoutException || "image_download_timeout".equals(msg)) return "timeout";
      if (error instanceof InterruptedException) return "interrupted";
      if ("image_download_size".equals(msg)) return "size";
      if (error instanceof IllegalArgumentException || "image_download_url_not_public_https".equals(msg))
        return "unsafe_host";
      if (msg != null && msg.matches("image_download_http_[1-5][0-9]{2}")) return msg.substring(15);
    }
    return "network";
  }
}
